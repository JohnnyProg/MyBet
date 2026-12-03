-- Stage 4: the wallet's decision on a bet. A bet leaves PENDING once, to ACCEPTED or REJECTED;
-- a rejected bet, and only a rejected bet, keeps the wallet's reason. Existing PENDING bets stay valid.
ALTER TABLE bets DROP CONSTRAINT bets_status_check;
ALTER TABLE bets ADD CONSTRAINT bets_status_check CHECK (status IN ('PENDING','ACCEPTED','REJECTED'));
ALTER TABLE bets ADD COLUMN rejection_reason varchar(32)
    CONSTRAINT bets_rejection_reason_check CHECK (rejection_reason IN ('INSUFFICIENT_FUNDS','WALLET_NOT_FOUND'));
ALTER TABLE bets ADD CONSTRAINT bets_reason_iff_rejected CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL));
