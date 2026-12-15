-- KEYS: counters (one registration-IP key, or login-username + login-IP keys).
-- ARGV: mode (CHECK, INCREMENT, ACQUIRE, RESET), windowMillis, then one limit per key.
-- Return 0 if allowed; otherwise remaining wait in milliseconds (maximum across blocked keys).
local mode = ARGV[1]
local window = tonumber(ARGV[2])
if mode == 'RESET' then
    for _, key in ipairs(KEYS) do
        redis.call('DEL', key)
    end
    return 0
end
if mode == 'CHECK' or mode == 'ACQUIRE' then
    local retry = 0
    for i, key in ipairs(KEYS) do
        local count = tonumber(redis.call('GET', key) or '0')
        if count >= tonumber(ARGV[i + 2]) then
            local ttl = redis.call('PTTL', key)
            -- Repair a pre-existing non-expiring counter; never extend a valid window.
            if ttl < 0 then
                redis.call('PEXPIRE', key, window)
                ttl = window
            end
            retry = math.max(retry, ttl, 1)
        end
    end
    if retry > 0 then
        return retry
    end
    if mode == 'CHECK' then
        return 0
    end
end
if mode == 'INCREMENT' or mode == 'ACQUIRE' then
    for _, key in ipairs(KEYS) do
        local count = redis.call('INCR', key)
        if count == 1 or redis.call('PTTL', key) < 0 then
            redis.call('PEXPIRE', key, window)
        end
    end
    return 0
end
return redis.error_reply('Unsupported rate limit operation')
