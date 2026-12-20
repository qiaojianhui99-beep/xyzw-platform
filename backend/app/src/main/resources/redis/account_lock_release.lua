-- KEYS[1] = xyzw:lock:game-token:{tokenId}
-- ARGV[1] = ownerToken
if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('DEL', KEYS[1])
end
return 0
