-- KEYS: refresh hash, expected user's session set.
-- ARGV: sid, expectedUserId, previousHash, nextHash, currentDbAuthVersion, activeFlag, slidingMillis.
-- Positive = lease milliseconds; -1 = INVALID; -2 = REVOKED; -3 = REPLAY (old secret on live session).
if redis.call('EXISTS', KEYS[1]) == 0 then
    redis.call('SREM', KEYS[2], ARGV[1])
    return -1
end
-- A caller/lookup mismatch must never mutate somebody else's session.
if redis.call('HGET', KEYS[1], 'userId') ~= ARGV[2] then
    return -1
end
local function removeSession()
    redis.call('DEL', KEYS[1])
    redis.call('SREM', KEYS[2], ARGV[1])
end
local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
local absolute = tonumber(redis.call('HGET', KEYS[1], 'absoluteExpiresAt') or '0')
if redis.call('HGET', KEYS[1], 'status') ~= 'VALID' or now >= absolute then
    removeSession()
    return -1
end
if redis.call('HGET', KEYS[1], 'tokenHash') ~= ARGV[3] then
    -- Live valid session presented an outdated secret: treat as replay and revoke the session.
    removeSession()
    return -3
end
-- auth_version is BIGINT: compare exact decimal strings, never Lua floating-point numbers.
if ARGV[6] ~= '1' or redis.call('HGET', KEYS[1], 'av') ~= ARGV[5] then
    removeSession()
    return -2
end
local ttl = math.min(tonumber(ARGV[7]), absolute - now)
redis.call('HINCRBY', KEYS[1], 'generation', 1)
redis.call('HSET', KEYS[1], 'tokenHash', ARGV[4])
redis.call('PEXPIREAT', KEYS[1], string.format('%.0f', now + ttl))
redis.call('SADD', KEYS[2], ARGV[1])
return ttl
