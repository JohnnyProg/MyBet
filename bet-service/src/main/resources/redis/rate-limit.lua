-- Fixed one-second window rate limit (design D5).
-- KEYS[1] = rl:bets:{userId}:{epochSecond}
-- Counts this request and returns the number of requests in the window. The first request of a
-- window sets a 2 s expiry, so old windows disappear on their own.
local count = redis.call('INCR', KEYS[1])
if count == 1 then
    redis.call('EXPIRE', KEYS[1], 2)
end
return count
