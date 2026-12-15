-- KEYS: user's session set. ARGV: expectedUserId.
-- The indexed hash keys are discovered inside this script; this design targets standalone Redis.
local members = redis.call('SMEMBERS', KEYS[1])
local removed = 0
for _, sid in ipairs(members) do
    local key = 'auth:rt:' .. sid
    if redis.call('HGET', key, 'userId') == ARGV[1] then
        removed = removed + redis.call('DEL', key)
    end
    -- Expired hashes and foreign members are removed from this user's index too.
    redis.call('SREM', KEYS[1], sid)
end
return removed
