-- One FIFO promotion per call. Admission tokens are generation fences for delayed releases.
local waiting, expiry, active, tokens, sequence, owners = unpack(KEYS)
local op, member, token = unpack(ARGV)
local cap, slots, waitMs, admitMs = tonumber(ARGV[4]), tonumber(ARGV[5]), tonumber(ARGV[6]), tonumber(ARGV[7])
local clock = redis.call('TIME')
local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
local function remove(id)
    redis.call('ZREM', waiting, id)
    redis.call('ZREM', expiry, id)
    redis.call('ZREM', active, id)
    redis.call('HDEL', tokens, id)
    redis.call('HDEL', owners, id)
end
if op == 'release' then
    if redis.call('HGET', tokens, member) == token then remove(member) end
    return 'OK'
end
-- Fence a late registration before its token can be returned to a caller.
if op == 'remaining' then
    if redis.call('HGET', tokens, member) ~= token then return '0' end
    return tostring(math.max(0, tonumber(redis.call('ZSCORE', expiry, member)) - now))
end
if op == 'leave' and redis.call('ZSCORE', expiry, member) then
    redis.call('ZADD', expiry, 0, member)
end
-- Retain the slot until the DB revocation succeeds. Retrying is safe by token.
for _,id in ipairs(redis.call('ZRANGEBYSCORE', expiry, '-inf', now)) do
    local old = redis.call('HGET', tokens, id)
    if old then return 'expired:' .. id .. ':' .. old end
    remove(id)
end
if op == 'join' and not redis.call('ZSCORE', expiry, member) then
    if redis.call('ZCARD', expiry) >= cap then return 'FULL' end
    redis.call('ZADD', waiting, redis.call('INCR', sequence), member)
    redis.call('ZADD', expiry, now + waitMs, member)
    redis.call('HSET', owners, member, token)
end
if op == 'poll' then
    if redis.call('HGET', owners, member) ~= token then return 'UNVERIFIED' end
    if redis.call('ZCARD', active) < slots and redis.call('ZCARD', waiting) > 0 then
        return 'PROMOTE'
    end
end
if op == 'promote' and redis.call('ZCARD', active) < slots then
    local head = redis.call('ZPOPMIN', waiting, 1)[1]
    if head then
        redis.call('ZADD', active, now + admitMs, head)
        redis.call('ZADD', expiry, now + admitMs, head)
        redis.call('HSET', tokens, head, token)
        return head
    end
end
local rank = redis.call('ZRANK', waiting, member)
if rank then return tostring(rank + 1) end
return redis.call('HGET', tokens, member) or 'NONE'
