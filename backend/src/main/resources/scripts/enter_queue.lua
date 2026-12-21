-- KEYS[1]: queue:concert:{concertId}:active
-- KEYS[2]: queue:concert:{concertId}:waiting
-- KEYS[3]: queue:concert:{concertId}:ticket_counter
-- KEYS[4]: queue:scheduler:active_concerts
-- ARGV[1]: User ID
-- ARGV[2]: Concert ID
-- ARGV[3]: Current Epoch Seconds

local activeKey = KEYS[1]
local waitingKey = KEYS[2]
local counterKey = KEYS[3]
local activeConcertsKey = KEYS[4]
local userId = ARGV[1]
local concertId = ARGV[2]
local now = tonumber(ARGV[3])

-- 校验活跃用户：验证是否为拥有有效过期时间的已准入用户
local activeScore = redis.call('ZSCORE', activeKey, userId)
if activeScore then
    if tonumber(activeScore) > now then
        redis.call('SADD', activeConcertsKey, concertId)
        return -1 -- 约定返回码：返回 -1 时在 Java 侧按 "ACTIVE" 处理
    end

    -- 立即从活跃用户集合中移除已过期的成员
    redis.call('ZREM', activeKey, userId)
end

-- 激活触发器 (SADD)，使定时调度器轮询该演唱会队列
redis.call('SADD', activeConcertsKey, concertId)

-- 校验是否已入队：确认用户是否已在等待队列中等待
local existingScore = redis.call('ZSCORE', waitingKey, userId)
if existingScore then
    return tonumber(existingScore) -- 若已存在则直接返回原排队号
end

-- 处理新入队并分配排队号
local newScore = redis.call('INCR', counterKey)
redis.call('ZADD', waitingKey, newScore, userId)

-- 返回分配的排队号
return tonumber(newScore)