-- Placed bets and bet-service's transactional outbox. Only bet-service uses bet_db.
-- The CHECK constraints repeat the domain rules (Bet) as a safety net.
-- No foreign key to matches: the catalog is a projection of another service's events and may lag.
CREATE TABLE bets (
    id          uuid          PRIMARY KEY,
    user_id     uuid          NOT NULL,
    match_id    uuid          NOT NULL,
    selection   varchar(1)    NOT NULL CHECK (selection IN ('1','X','2')),
    stake       numeric(12,2) NOT NULL CHECK (stake > 0),
    odds        numeric(8,2)  NOT NULL CHECK (odds >= 1.01),
    -- Named so Stage 4 can replace it when ACCEPTED / REJECTED arrive.
    status      varchar(16)   NOT NULL CONSTRAINT bets_status_check CHECK (status IN ('PENDING')),
    created_at  timestamptz   NOT NULL,
    version     bigint        NOT NULL DEFAULT 0
);
-- GET /users/{id}/bets: newest first
CREATE INDEX bets_user_created_idx ON bets (user_id, created_at DESC, id DESC);

CREATE TABLE outbox (
    id            uuid         PRIMARY KEY,           -- = the event's eventId
    aggregate_id  uuid         NOT NULL,              -- betId
    topic         varchar(100) NOT NULL,
    message_key   varchar(100) NOT NULL,
    payload       text         NOT NULL,              -- JSON exactly as published
    status        varchar(16)  NOT NULL CHECK (status IN ('PENDING','SENT')),
    created_at    timestamptz  NOT NULL,
    sent_at       timestamptz,
    CONSTRAINT sent_at_when_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);
-- Relay polling: pending rows in creation order
CREATE INDEX outbox_pending_idx ON outbox (created_at, id) WHERE status = 'PENDING';
