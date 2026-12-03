-- Stage 5: settled bets. An accepted bet ends WON or LOST with the payout settlement-service computed;
-- a settled bet, and only a settled bet, carries its payout. Existing bets (none settled) stay valid.
ALTER TABLE bets DROP CONSTRAINT bets_status_check;
ALTER TABLE bets ADD CONSTRAINT bets_status_check
    CHECK (status IN ('PENDING','ACCEPTED','REJECTED','WON','LOST'));
-- stake numeric(12,2) x odds numeric(8,2) can exceed 14 digits
ALTER TABLE bets ADD COLUMN payout numeric(20,2);
ALTER TABLE bets ADD CONSTRAINT bets_payout_iff_settled CHECK ((status IN ('WON','LOST')) = (payout IS NOT NULL));
ALTER TABLE bets ADD CONSTRAINT bets_payout_fits_outcome
    CHECK (payout IS NULL OR (status = 'WON' AND payout > 0) OR (status = 'LOST' AND payout = 0));
