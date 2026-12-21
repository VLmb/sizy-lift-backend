package com.sizylift.backend.historyimport.service;

import org.springframework.http.HttpStatus;

/** Только безопасные сообщения: присланные строки и ответ модели в ответ и в логи не попадают. */
public class HistoryImportFailure extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public HistoryImportFailure(HttpStatus status, String code, String message) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static HistoryImportFailure disabled() {
        return new HistoryImportFailure(HttpStatus.SERVICE_UNAVAILABLE, "history_import_disabled",
                "Разбор незнакомых форматов сейчас недоступен.");
    }
    public static HistoryImportFailure invalid(String message) {
        return new HistoryImportFailure(HttpStatus.BAD_REQUEST, "invalid_history_import", message);
    }
    public static HistoryImportFailure limit() {
        return new HistoryImportFailure(HttpStatus.TOO_MANY_REQUESTS, "history_import_daily_limit",
                "На сегодня разборов больше нет. Попробуйте завтра.");
    }
    /** Модель не ответила или ответила не по шаблону: ничего не записано, запрос можно повторить. */
    public static HistoryImportFailure model() {
        return new HistoryImportFailure(HttpStatus.BAD_GATEWAY, "history_import_model_failed",
                "Не удалось разобрать. Попробуйте ещё раз.");
    }
    /** Модель не нашла в таблице даты и упражнения. */
    public static HistoryImportFailure columnsNotFound() {
        return new HistoryImportFailure(HttpStatus.UNPROCESSABLE_CONTENT, "history_columns_not_found",
                "Не нашли в таблице даты и упражнения.");
    }
}
