-- Wallets, their append-only ledger and wallet-service's transactional outbox. Only wallet-service uses wallet_db.
-- The CHECK constraints repeat the domain rules (Wallet, LedgerEntry) as a last line of defence.
CREATE TABLE wallets (
    user_id    uuid          PRIMARY KEY,
    available  numeric(14,2) NOT NULL DEFAULT 0 CONSTRAINT wallets_available_non_negative CHECK (available >= 0),
    reserved   numeric(14,2) NOT NULL DEFAULT 0 CONSTRAINT wallets_reserved_non_negative  CHECK (reserved  >= 0),
    version    bigint        NOT NULL DEFAULT 0,      -- optimistic lock (WalletEntity @Version)
    created_at timestamptz   NOT NULL
);

CREATE TABLE transactions (                           -- the ledger: one row per balance change
    id         uuid          PRIMARY KEY,
    wallet_id  uuid          NOT NULL REFERENCES wallets (user_id),
    -- Named so Stage 5 can add RELEASE / PAYOUT.
    type       varchar(16)   NOT NULL CONSTRAINT transactions_type_check CHECK (type IN ('DEPOSIT','RESERVE')),
    amount     numeric(14,2) NOT NULL CHECK (amount > 0),
    bet_id     uuid,
    created_at timestamptz   NOT NULL,
    CONSTRAINT bet_id_iff_bet_type CHECK ((type = 'DEPOSIT') = (bet_id IS NULL))
);
CREATE INDEX transactions_wallet_created_idx ON transactions (wallet_id, created_at);
-- A bet's stake is reserved at most once, even when bet.placed is delivered again.
CREATE UNIQUE INDEX transactions_one_reserve_per_bet ON transactions (bet_id) WHERE type = 'RESERVE';

-- Ledger entries are never changed (TRUNCATE stays possible for test cleanup).
CREATE FUNCTION transactions_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'transactions is append-only: % not allowed', TG_OP; END $$;
CREATE TRIGGER transactions_no_update_delete BEFORE UPDATE OR DELETE ON transactions
    FOR EACH ROW EXECUTE FUNCTION transactions_append_only();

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
