-- Stage 5: settled bets in the ledger. A won bet is recorded by one PAYOUT entry (amount = payout; it also
-- releases the stake reserved by the bet's RESERVE entry); a lost bet by one SETTLEMENT_LOSS entry (amount = stake).
-- bet_id_iff_bet_type ((type = 'DEPOSIT') = (bet_id IS NULL)) already requires a bet id for both.
ALTER TABLE transactions DROP CONSTRAINT transactions_type_check;
ALTER TABLE transactions ADD CONSTRAINT transactions_type_check
    CHECK (type IN ('DEPOSIT','RESERVE','PAYOUT','SETTLEMENT_LOSS'));
-- A bet is settled at most once, even when bet.settled is delivered again.
CREATE UNIQUE INDEX transactions_one_settlement_per_bet ON transactions (bet_id)
    WHERE type IN ('PAYOUT','SETTLEMENT_LOSS');
