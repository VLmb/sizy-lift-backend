--liquibase formatted sql

--changeset sizylift:062-mcp
CREATE TABLE sizylift.mcp_access (
    user_id uuid PRIMARY KEY REFERENCES sizylift.user_account(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT true,
    writable boolean NOT NULL DEFAULT true,
    require_approval boolean NOT NULL DEFAULT true,
    videos boolean NOT NULL DEFAULT false
);

CREATE TABLE sizylift.mcp_action (
    user_id uuid NOT NULL REFERENCES sizylift.user_account(id) ON DELETE CASCADE,
    id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    operation text NOT NULL,
    details jsonb NOT NULL,
    item jsonb NOT NULL,
    previous jsonb,
    revision bigint,
    state text NOT NULL DEFAULT 'pending',
    PRIMARY KEY (user_id,id)
);
CREATE INDEX mcp_action_recent ON sizylift.mcp_action(user_id,created_at DESC);

CREATE TABLE sizylift.mcp_memory (
    user_id uuid NOT NULL REFERENCES sizylift.user_account(id) ON DELETE CASCADE,
    id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('live','note','measurement')),
    revision bigint NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    payload jsonb,
    PRIMARY KEY (user_id,id)
);

--rollback DROP TABLE sizylift.mcp_memory, sizylift.mcp_action, sizylift.mcp_access;
