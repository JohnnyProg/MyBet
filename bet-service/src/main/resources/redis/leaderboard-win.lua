-- Counts a won bet on the leaderboard exactly once (Stage 5 design D8).
-- KEYS[1] = set of counted bet ids, KEYS[2] = leaderboard sorted set
-- ARGV[1] = betId, ARGV[2] = payout in integer cents, ARGV[3] = userId
-- Returns 1 when the bet was counted now, 0 when it had been counted before.
if redis.call('SADD', KEYS[1], ARGV[1]) == 1 then
    redis.call('ZINCRBY', KEYS[2], ARGV[2], ARGV[3])
    return 1
end
return 0
