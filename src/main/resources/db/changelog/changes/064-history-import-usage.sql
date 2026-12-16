--liquibase formatted sql

--changeset sizylift:064-history-import-usage
-- Суточный лимит вызовов модели импорта истории (docs/history-import.md). Сами данные импорта не хранятся.
CREATE TABLE sizylift.history_import_daily_usage (
    user_id    uuid    NOT NULL REFERENCES sizylift.user_account (id) ON DELETE CASCADE,
    usage_date date    NOT NULL,
    requests   integer NOT NULL CHECK (requests > 0),
    PRIMARY KEY (user_id, usage_date)
);

--rollback DROP TABLE sizylift.history_import_daily_usage;
