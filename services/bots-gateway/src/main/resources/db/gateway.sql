--liquibase formatted sql

--changeset bots:1
CREATE TABLE routes (
    subject text PRIMARY KEY,
    user_id bigint,
    chat_id text,
    available boolean NOT NULL DEFAULT false,
    observed_at bigint NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX one_route_per_channel ON routes(user_id, split_part(subject, ':', 1));

CREATE TABLE tickets (
    digest text PRIMARY KEY,
    subject text NOT NULL,
    display_name text NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '5 minutes',
    used boolean NOT NULL DEFAULT false
);
CREATE TABLE inbox (
    event_key text PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE feed (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    position text NOT NULL,
    checked_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE order_states (
    order_id bigint PRIMARY KEY,
    status text NOT NULL,
    reason text,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE subscriptions (
    order_id bigint PRIMARY KEY REFERENCES order_states,
    user_id bigint NOT NULL,
    subject text NOT NULL REFERENCES routes
);
CREATE TABLE deliveries (
    job_key text PRIMARY KEY,
    order_id bigint REFERENCES order_states,
    welcome_subject text REFERENCES routes,
    state text NOT NULL DEFAULT 'PENDING',
    attempts int NOT NULL DEFAULT 0,
    due_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((order_id IS NULL) <> (welcome_subject IS NULL))
);
CREATE INDEX pending_deliveries ON deliveries(due_at) WHERE state = 'PENDING';

--changeset bots:2
CREATE TABLE pairings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    digest text UNIQUE NOT NULL,
    user_id bigint NOT NULL,
    provider text NOT NULL,
    subject text,
    comparison_code text,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '5 minutes',
    state text NOT NULL DEFAULT 'PENDING'
);

--changeset bots:3
ALTER TABLE deliveries ADD COLUMN reply_kind text NOT NULL DEFAULT 'START';

--changeset bots:4
ALTER TABLE tickets
    ADD COLUMN operation text,
    ADD COLUMN actor bigint,
    ADD COLUMN lease_id uuid,
    ADD COLUMN lease_until timestamptz,
    ADD COLUMN attempts int NOT NULL DEFAULT 0;
ALTER TABLE pairings
    ADD COLUMN lease_id uuid,
    ADD COLUMN lease_until timestamptz;

--changeset bots:5
ALTER TABLE feed
    ADD COLUMN caught_up boolean NOT NULL DEFAULT false,
    ADD COLUMN recovering boolean NOT NULL DEFAULT false,
    ADD COLUMN generation bigint NOT NULL DEFAULT 0;
ALTER TABLE order_states ADD COLUMN generation bigint NOT NULL DEFAULT 0;
ALTER TABLE deliveries
    ADD COLUMN lease_id uuid,
    ADD COLUMN finished_at timestamptz;
CREATE INDEX deliveries_order ON deliveries(order_id) WHERE order_id IS NOT NULL;

--changeset bots:6
CREATE TABLE delivery_control (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    paused boolean NOT NULL DEFAULT false
);
INSERT INTO delivery_control DEFAULT VALUES;
