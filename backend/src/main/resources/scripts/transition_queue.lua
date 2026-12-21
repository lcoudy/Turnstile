-- KEYS[1]: queue:concert:{concertId}:waiting
-- KEYS[2]: queue:concert:{concertId}:active
-- KEYS[3]: queue:scheduler:active_concerts
-- ARGV[1]: 允许的最大总容量
-- ARGV[2]: 过期时间 (Unix Timestamp)
-- ARGV[3]: 每秒准入限额 (Batch Size / N)
-- ARGV[4]: 演唱会 ID
-- ARGV[5]: 当前基准时间 (Unix Timestamp)
-- Score: 过期时间

local waitingKey = KEYS[1]
local activeKey = KEYS[2]
local activeConcertsKey = KEYS[3]
local maxCapacity = tonumber(ARGV[1])
local expireScore = tonumber(ARGV[2])
local batchSize = tonumber(ARGV[3])
local concertId = ARGV[4]
local now = tonumber(ARGV[5])

-- 计算容量前，批量移除已超过过期时间 (Score) 的活跃用户
redis.call('ZREMRANGEBYSCORE', activeKey, '-inf', now)

-- 通过 ZCARD 查询当前活跃用户数
local currentActiveCount = redis.call('ZCARD', activeKey)
local availableSlots = maxCapacity - currentActiveCount
local enteredUsers = {}

if availableSlots > 0 then
    -- 取空余名额 (N) 与配置 TPS 上限中的较小值 (Throttling)
    local admissionCount = math.min(availableSlots, batchSize)

    if admissionCount > 0 then
        -- 使用 ZPOPMIN 进行原子提取并删除
        local poppedElements = redis.call('ZPOPMIN', waitingKey, admissionCount)

        -- ZPOPMIN 的返回值为 [member1, score1, member2, score2...] 形式的数组
        -- 按步长 2 遍历，仅提取 userId 执行 ZADD
        for i = 1, #poppedElements, 2 do
            local userId = poppedElements[i]
            redis.call('ZADD', activeKey, expireScore, userId)
            table.insert(enteredUsers, userId)
        end
    end
end

-- 从 active_concerts 列表中移除，避免定时调度器无效轮询
if redis.call('ZCARD', waitingKey) == 0 and redis.call('ZCARD', activeKey) == 0 then
    redis.call('SREM', activeConcertsKey, concertId)
end

return enteredUsers