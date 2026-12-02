-- Atomic compare-and-set of the latest odds of one match (design D6).
-- KEYS[1] = odds:{matchId}
-- ARGV    = version, market, price 1, price X, price 2, updatedAt (ISO-8601)
-- Writes only if no odds are cached or ARGV[1] is strictly greater than the cached version.
-- Returns 1 if written, 0 if the cached version is equal or newer.
local current = redis.call('HGET', KEYS[1], 'version')
if current and tonumber(current) >= tonumber(ARGV[1]) then
    return 0
end
redis.call('HSET', KEYS[1], 'version', ARGV[1], 'market', ARGV[2],
           '1', ARGV[3], 'X', ARGV[4], '2', ARGV[5], 'updatedAt', ARGV[6])
return 1
