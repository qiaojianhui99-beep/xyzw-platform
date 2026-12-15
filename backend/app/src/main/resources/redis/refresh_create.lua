-- KEYS: refresh hash, user's session set (standalone Redis).
-- ARGV: sid, userId, SHA-256(secret), authVersion, slidingMillis, absoluteMillis.
if redis.call('EXISTS', KEYS[1]) == 1 then
    return 0
end
local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
local absolute = now + tonumber(ARGV[6])
local ttl = math.min(tonumber(ARGV[5]), tonumber(ARGV[6]))
redis.call('HSET', KEYS[1],
    'userId', ARGV[2], 'tokenHash', ARGV[3], 'av', ARGV[4], 'status', 'VALID',
    'createdAt', string.format('%.0f', now),
    'absoluteExpiresAt', string.format('%.0f', absolute), 'generation', '1')
redis.call('PEXPIREAT', KEYS[1], string.format('%.0f', now + ttl))
redis.call('SADD', KEYS[2], ARGV[1])
return ttl
