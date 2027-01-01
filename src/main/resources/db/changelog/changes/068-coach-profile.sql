--liquibase formatted sql

--changeset sizylift:068-coach-profile
-- Профиль тренера: что видят его подопечные. Отдельно от профиля спортсмена, чтобы вес и рост тренера
-- не попали подопечным.
CREATE TABLE sizylift.coach_profile (
    user_id    uuid        PRIMARY KEY REFERENCES sizylift.user_account (id) ON DELETE CASCADE,
    about      text        CHECK (char_length(about) BETWEEN 1 AND 600),
    telegram   text        CHECK (char_length(telegram) BETWEEN 1 AND 32),
    phone      text        CHECK (char_length(phone) BETWEEN 1 AND 32),
    email      text        CHECK (char_length(email) BETWEEN 1 AND 254),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Фото загружается до сохранения профиля: без места в списке (position) его видит только сам тренер.
CREATE TABLE sizylift.coach_photo (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES sizylift.user_account (id) ON DELETE CASCADE,
    position   smallint    CHECK (position BETWEEN 0 AND 5),
    jpeg       bytea       NOT NULL CHECK (octet_length(jpeg) BETWEEN 1 AND 2097152),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX coach_photo_user ON sizylift.coach_photo (user_id, position);

--rollback DROP TABLE sizylift.coach_photo;
--rollback DROP TABLE sizylift.coach_profile;
