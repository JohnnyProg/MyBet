-- Compare-and-delete of an idempotency claim (design D4).
-- KEYS[1] = idem:{key}
-- ARGV[1] = the exact IN_PROGRESS value this request stored when it claimed the key
-- Deletes the key only if it still holds that value, so a slow request never deletes another
-- request's claim or a completed result. Returns 1 if deleted, 0 otherwise.
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0
