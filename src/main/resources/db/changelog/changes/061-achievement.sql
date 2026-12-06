--liquibase formatted sql

--changeset sizylift:061-achievement
ALTER TABLE sizylift.published_aggregate DROP CONSTRAINT published_aggregate_type_check;
ALTER TABLE sizylift.published_aggregate ADD CONSTRAINT published_aggregate_type_check
    CHECK (type IN ('workout', 'program', 'exercise', 'athlete_profile', 'one_rep_max', 'injury',
                    'contraindication', 'workout_reschedule', 'workout_comment', 'standalone_workout',
                    'program_decision', 'achievement'));

-- Медаль за разрядный норматив (docs/sync.md, «Медали»): свой дневник, тренеру не видна.
-- workout_id без ссылки: тренировка может прийти позже медали или быть удалена.
CREATE TABLE sizylift.achievement (
    user_id           uuid        NOT NULL REFERENCES sizylift.user_account (id) ON DELETE CASCADE,
    id                uuid        NOT NULL,
    federation        text        NOT NULL,
    discipline        text        NOT NULL CHECK (discipline IN ('powerlifting', 'squat', 'bench', 'deadlift')),
    source            text        NOT NULL CHECK (source IN ('fact', 'e1rm')),
    rank              text        NOT NULL CHECK (rank IN ('3', '2', '1', 'kms', 'ms', 'msmk', 'elite', 'pro')),
    origin            text        NOT NULL CHECK (origin IN ('auto', 'manual')),
    achieved_on       date        NOT NULL,
    value_grams       integer     CHECK (value_grams IS NULL OR value_grams > 0),
    standard_grams    integer     NOT NULL CHECK (standard_grams > 0),
    body_weight_grams integer     CHECK (body_weight_grams IS NULL OR body_weight_grams > 0),
    weight_class      text        NOT NULL,
    sex               text        NOT NULL CHECK (sex IN ('male', 'female')),
    equipment         text        NOT NULL CHECK (equipment IN ('raw', 'wraps', 'single-ply', 'multi-ply')),
    doping            text        NOT NULL CHECK (doping IN ('tested', 'untested')),
    workout_id        uuid,
    place             text,
    revoked_at        timestamptz,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    PRIMARY KEY (user_id, id),
    CHECK (origin = 'manual' OR workout_id IS NOT NULL)
);

--rollback DROP TABLE sizylift.achievement;
--rollback DELETE FROM sizylift.sync_feed WHERE type = 'achievement';
--rollback DELETE FROM sizylift.aggregate_client_version WHERE type = 'achievement';
--rollback DELETE FROM sizylift.aggregate_conflict WHERE type = 'achievement';
--rollback DELETE FROM sizylift.published_aggregate WHERE type = 'achievement';
--rollback ALTER TABLE sizylift.published_aggregate DROP CONSTRAINT published_aggregate_type_check;
--rollback ALTER TABLE sizylift.published_aggregate ADD CONSTRAINT published_aggregate_type_check CHECK (type IN ('workout', 'program', 'exercise', 'athlete_profile', 'one_rep_max', 'injury', 'contraindication', 'workout_reschedule', 'workout_comment', 'standalone_workout', 'program_decision'));
