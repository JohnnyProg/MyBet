-- settlement-service's own data. Only settlement-service uses settlement_db.
-- The CHECK constraints repeat the domain rules (AcceptedBet, Settlement) as a last line of defence.

-- One row per match seen by settlement: the lock both flows take before settling (design D5),
-- and the result once its FINISHED event was consumed, so a late bet.accepted settles at once.
CREATE TABLE matches (
    match_id    uuid        PRIMARY KEY,
    result      varchar(1)  CHECK (result IN ('1','X','2')),
    finished_at timestamptz,
    CONSTRAINT result_iff_finished CHECK ((result IS NULL) = (finished_at IS NULL))
);

-- Projection of bet.accepted: the bets settlement will settle.
CREATE TABLE accepted_bets (
    bet_id      uuid          PRIMARY KEY,
    user_id     uuid          NOT NULL,
    match_id    uuid          NOT NULL,
    selection   varchar(1)    NOT NULL CHECK (selection IN ('1','X','2')),
    stake       numeric(12,2) NOT NULL CHECK (stake > 0),
    odds        numeric(8,2)  NOT NULL CHECK (odds >= 1.01),
    accepted_at timestamptz   NOT NULL
);
CREATE INDEX accepted_bets_match_idx ON accepted_bets (match_id);

-- The final result of each bet: at most one per bet, never changed.
CREATE TABLE settlements (
    bet_id     uuid          PRIMARY KEY REFERENCES accepted_bets (bet_id),
    user_id    uuid          NOT NULL,
    match_id   uuid          NOT NULL,
    outcome    varchar(4)    NOT NULL CHECK (outcome IN ('WON','LOST')),
    -- stake numeric(12,2) x odds numeric(8,2) can exceed 14 digits
    payout     numeric(20,2) NOT NULL CHECK (payout >= 0),
    settled_at timestamptz   NOT NULL,
    CONSTRAINT payout_matches_outcome CHECK ((outcome = 'WON') = (payout > 0))
);
CREATE INDEX settlements_match_idx ON settlements (match_id);

-- Settlements are never changed (TRUNCATE stays possible for test cleanup).
CREATE FUNCTION settlements_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'settlements is append-only: % not allowed', TG_OP; END $$;
CREATE TRIGGER settlements_no_update_delete BEFORE UPDATE OR DELETE ON settlements
    FOR EACH ROW EXECUTE FUNCTION settlements_append_only();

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
