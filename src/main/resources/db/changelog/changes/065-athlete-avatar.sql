--liquibase formatted sql

--changeset sizylift:065-athlete-avatar
-- Сохраняем версию удаления, чтобы другое устройство не вернуло старую фотографию.
CREATE TABLE sizylift.athlete_avatar (
    user_id uuid PRIMARY KEY REFERENCES sizylift.user_account(id) ON DELETE CASCADE,
    version uuid NOT NULL,
    jpeg bytea CHECK (octet_length(jpeg) BETWEEN 1 AND 2097152)
);

--rollback DROP TABLE sizylift.athlete_avatar;
