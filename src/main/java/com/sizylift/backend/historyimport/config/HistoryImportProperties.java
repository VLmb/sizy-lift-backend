package com.sizylift.backend.historyimport.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Импорт истории тренировок (docs/history-import.md). Включается вместе с AI-импортом программ
 * ({@code sizylift.imports.enabled}) и ходит в тот же DeepSeek. {@code dailyLimit} — вызовов модели в сутки на
 * пользователя: карта колонок одного файла — один вызов, текст — по вызову на часть до {@code maxTextChars}.
 */
@ConfigurationProperties("sizylift.history-import")
public record HistoryImportProperties(@DefaultValue("60") int dailyLimit, @DefaultValue("12000") int maxTextChars,
        @DefaultValue("60") int maxColumns, @DefaultValue("40") int maxRows, @DefaultValue("200") int maxCellChars,
        @DefaultValue("2m") Duration timeout, @DefaultValue("16384") int maxOutputTokens) {
    public HistoryImportProperties {
        if (dailyLimit < 1 || maxTextChars < 1 || maxColumns < 1 || maxRows < 1 || maxCellChars < 1
                || timeout.isNegative() || timeout.isZero() || maxOutputTokens < 1) {
            throw new IllegalArgumentException("Некорректные ограничения импорта истории");
        }
    }
}
