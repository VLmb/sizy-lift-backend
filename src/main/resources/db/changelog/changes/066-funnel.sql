--liquibase formatted sql

--changeset sizylift:066-funnel
CREATE TABLE sizylift.funnel_event (
    id uuid PRIMARY KEY,
    visitor uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    event varchar(24) NOT NULL,
    device varchar(12) NOT NULL,
    source varchar(80) NOT NULL,
    campaign varchar(80) NOT NULL,
    content varchar(80) NOT NULL,
    playback_second smallint
);
CREATE INDEX funnel_event_time ON sizylift.funnel_event (occurred_at);
--rollback DROP TABLE sizylift.funnel_event;
