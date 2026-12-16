--liquibase formatted sql

--changeset sizylift:063-body-weight
ALTER TABLE sizylift.published_aggregate DROP CONSTRAINT published_aggregate_type_check;
ALTER TABLE sizylift.published_aggregate ADD CONSTRAINT published_aggregate_type_check
    CHECK (type IN ('workout', 'program', 'exercise', 'athlete_profile', 'one_rep_max', 'injury',
                    'contraindication', 'workout_reschedule', 'workout_comment', 'standalone_workout',
                    'program_decision', 'achievement', 'body_weight'));

-- Журнал веса тела (docs/sync.md, «Вес тела»): одна запись на день, свой дневник, тренеру не виден.
-- id выводится из даты на устройстве; уникальность дня здесь не требуется: старый клиент мог прислать другой id,
-- приложение при получении оставляет одну запись дня.
CREATE TABLE sizylift.body_weight (
    user_id      uuid        NOT NULL REFERENCES sizylift.user_account (id) ON DELETE CASCADE,
    id           uuid        NOT NULL,
    measured_on  date        NOT NULL,
    weight_grams integer     NOT NULL CHECK (weight_grams BETWEEN 20000 AND 400000),
    note         text        CHECK (note IS NULL OR length(note) <= 200),
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    PRIMARY KEY (user_id, id)
);

--rollback DROP TABLE sizylift.body_weight;
--rollback DELETE FROM sizylift.sync_feed WHERE type = 'body_weight';
--rollback DELETE FROM sizylift.aggregate_client_version WHERE type = 'body_weight';
--rollback DELETE FROM sizylift.aggregate_conflict WHERE type = 'body_weight';
--rollback DELETE FROM sizylift.published_aggregate WHERE type = 'body_weight';
--rollback ALTER TABLE sizylift.published_aggregate DROP CONSTRAINT published_aggregate_type_check;
--rollback ALTER TABLE sizylift.published_aggregate ADD CONSTRAINT published_aggregate_type_check CHECK (type IN ('workout', 'program', 'exercise', 'athlete_profile', 'one_rep_max', 'injury', 'contraindication', 'workout_reschedule', 'workout_comment', 'standalone_workout', 'program_decision', 'achievement'));
