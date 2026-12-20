-- KEYS[1] = xyzw:lock:game-token:{tokenId}
-- ARGV[1] = ownerToken
-- ARGV[2] = ttl milliseconds
if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return 0
