package com.sizylift.backend.historyimport.model;

/**
 * Один вызов модели импорта истории: инструкция и сообщение, ответ — текст целиком. Ответу не верим на слово:
 * сервис разбирает его строго и проверяет по запросу.
 */
public interface HistoryImportModel {
    /** {@code truncated} — ответ обрезан по лимиту вывода: готовые строки годятся, остальное потеряно. */
    record Reply(String text, boolean truncated, int inputTokens, int outputTokens) { }

    /** Таймаут, ошибка провайдера или пустой ответ — {@link Unavailable}. */
    Reply complete(String instructions, String message);

    /** Выключенная модель отвечает false: запрос не тратит суточный лимит. */
    default boolean available() { return true; }

    class Unavailable extends RuntimeException {
        public Unavailable() { super("Модель импорта истории недоступна", null, false, false); }
    }
}
