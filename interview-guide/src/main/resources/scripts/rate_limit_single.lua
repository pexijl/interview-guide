-- 多维度限流脚本
-- 基于滑动时间窗口的原子限流
-- 同一方法上的多条 @RateLimit 规则会在一次 Lua 调用中完成检查和扣减
--
-- 参数说明：
-- KEYS[i]: 第 i 条限流维度键
-- ARGV[1]: 当前时间戳（毫秒）
-- ARGV[2]: 请求唯一标识
-- ARGV[3]: 规则数量
-- 从 ARGV[4] 开始，每条规则 3 个参数：
--   申请令牌数、时间窗口（毫秒）、最大令牌数（窗口内允许的总数）
--
-- 返回值说明：
--   全部通过：{ 1, 0 }
--   第 i 条不足：{ -i, wait_ms }
--     i       不满足的规则序号（1-based），调用方据此定位是哪条规则失败
--     wait_ms 建议的重试间隔（毫秒），即该维度最早一批令牌释放所需时间，
--             调用方在 timeout 预算内按此间隔重试，避免盲目轮询
--
-- 注意：脚本内不做任何等待。Redis 以单线程执行 Lua，脚本内 sleep 会阻塞整个实例，
--       因此"等待令牌"必须由调用方在脚本之外完成。

local now_ms = tonumber(ARGV[1])
local request_id = ARGV[2]
local rule_count = tonumber(ARGV[3])

local current_values = {}
local permit_values = {}
local intervals = {}

-- 第一阶段：只读取并计算可用令牌。任一维度不满足时，不修改任何限流状态。
for i = 1, rule_count do
    local arg_index = 4 + (i - 1) * 3
    local key = KEYS[i]
    local permits = tonumber(ARGV[arg_index])
    local interval = tonumber(ARGV[arg_index + 1])
    local max_tokens = tonumber(ARGV[arg_index + 2])
    local value_key = key .. ":value"
    local permits_key = key .. ":permits"

    local current_val = tonumber(redis.call("get", value_key)) or max_tokens

    local expired_values = redis.call("zrangebyscore", permits_key, 0, now_ms - interval)
    if #expired_values > 0 then
        local expired_count = 0
        for _, v in ipairs(expired_values) do
            local p = tonumber(string.match(v, ":(%d+)$"))
            if p then
                expired_count = expired_count + p
            end
        end

        if expired_count > 0 then
            current_val = math.min(max_tokens, current_val + expired_count)
        end
    end

    if current_val < permits then
        -- 令牌不足：算出最早释放的那批令牌还要等多久，供调用方决定重试间隔。
        -- 取 zset 中 score 最小（写入最早）的记录，它在「写入时刻 + 窗口长度」时过期。
        local wait_ms = interval
        local earliest = redis.call("zrange", permits_key, 0, 0, "WITHSCORES")
        if earliest and #earliest >= 2 then
            local release_at = tonumber(earliest[2]) + interval
            wait_ms = release_at - now_ms
        end
        -- 至少 1ms，避免调用方 sleep(0) 退化成无间隔自旋
        if wait_ms < 1 then
            wait_ms = 1
        end
        return { -i, math.ceil(wait_ms) }
    end

    current_values[i] = current_val
    permit_values[i] = permits
    intervals[i] = interval
end

-- 第二阶段：所有维度都通过后再统一扣减。
for i = 1, rule_count do
    local key = KEYS[i]
    local value_key = key .. ":value"
    local permits_key = key .. ":permits"
    local permits = permit_values[i]
    local current_val = current_values[i]
    local interval = intervals[i]

    local permit_record = request_id .. ":" .. i .. ":" .. permits
    redis.call("zremrangebyscore", permits_key, 0, now_ms - interval)
    redis.call("zadd", permits_key, now_ms, permit_record)
    redis.call("set", value_key, current_val - permits)

    local expire_time = math.ceil(interval * 2 / 1000)
    if expire_time < 1 then expire_time = 1 end
    redis.call("expire", value_key, expire_time)
    redis.call("expire", permits_key, expire_time)
end

return { 1, 0 }
