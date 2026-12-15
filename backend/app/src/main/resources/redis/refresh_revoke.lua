-- KEYS: refresh hash, expected user's session set.
-- ARGV: sid, expectedUserId, secretHash, mode (COOKIE or AUTHENTICATED).
if redis.call('EXISTS', KEYS[1]) == 0 then
    redis.call('SREM', KEYS[2], ARGV[1])
    return 0
end
if redis.call('HGET', KEYS[1], 'userId') ~= ARGV[2] then
    return 0
end
if ARGV[4] == 'COOKIE' then
    -- A guessed secret cannot log somebody else out.
    if redis.call('HGET', KEYS[1], 'tokenHash') ~= ARGV[3] then
        return 0
    end
elseif ARGV[4] ~= 'AUTHENTICATED' then
    return 0
end
redis.call('DEL', KEYS[1])
redis.call('SREM', KEYS[2], ARGV[1])
return 1
