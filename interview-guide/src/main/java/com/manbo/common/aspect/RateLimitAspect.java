package com.manbo.common.aspect;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.exception.RateLimitExceededException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 限流 AOP 切面。
 *
 * <p>拦截标注了 {@code @RateLimit}（或可重复注解展开后的 {@code @RateLimit.Container}）的方法，
 * 把方法上所有限流规则打包成一次 Lua 调用，交给 Redis 完成"检查 + 扣减"的原子操作。</p>
 *
 * <p>为什么必须放进一次 Lua：多条规则（如"全局限 100/秒"+"单 IP 限 5/秒"）若逐条检查和扣减，
 * 会出现前几条已扣、后几条不足的"半成功"状态，导致令牌被白白消耗。
 * 脚本内部采用两阶段（先全查、再全扣）来规避这个问题。</p>
 *
 * <p>关于 {@code timeout}：等待发生在本切面而不是 Lua 脚本里。Redis 以单线程执行脚本，
 * 脚本内 sleep 会阻塞整个实例，因此脚本只返回"建议等待多久"，由这里在预算内循环重试。
 * {@code timeout = 0} 表示不等待，扣减失败即拒绝。</p>
 *
 * <p>触发限流时：配置了 {@code fallback} 则反射调用降级方法，否则抛
 * {@link RateLimitExceededException}，由 {@code GlobalExceptionHandler} 转为统一响应。</p>
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    /**
     * Redis 客户端，通过构造器注入（Lombok @RequiredArgsConstructor 生成）
     */
    private final RedissonClient redissonClient;

    /**
     * Lua 脚本全文，类加载时读入一次，供脚本重新加载时使用
     */
    private static final String LUA_SCRIPT;

    /**
     * 脚本的 SHA1 摘要，借助 EVALSHA 复用 Redis 侧已缓存的脚本，避免每次请求传输脚本体
     */
    private String luaScriptSha;

    /**
     * 脚本执行器，使用 StringCodec 保证参数以字符串形式与 Lua 交互
     */
    private RScript rScript;

    static {
        try {
            // 脚本放在 classpath:scripts/ 下，随 jar 一起打包
            ClassPathResource resource = new ClassPathResource("scripts/rate_limit_single.lua");
            LUA_SCRIPT = new String(resource.getContentAsByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 脚本缺失属于部署级错误，直接让应用启动失败，不做静默降级
            throw new IllegalStateException("加载限流 Lua 脚本失败", e);
        }
    }

    /**
     * Bean 初始化后预加载脚本：把脚本刷进 Redis 的脚本缓存并记住 SHA1。
     * <p>提前做一次，可避免首个请求承担 scriptLoad 的开销。
     */
    @jakarta.annotation.PostConstruct
    public void init() {
        rScript = redissonClient.getScript(StringCodec.INSTANCE);
        loadScript();
    }

    /**
     * 加载脚本并缓存 SHA1。Redis 重启会清空脚本缓存，届时需要重新调用本方法。
     */
    private void loadScript() {
        this.luaScriptSha = rScript.scriptLoad(LUA_SCRIPT);
        log.info("限流 Lua 脚本加载完成, SHA1: {}", luaScriptSha);
    }

    /**
     * 环绕通知：拦截带 {@code @RateLimit} 或 {@code @RateLimit.Container} 注解的方法。
     *
     * <p>同一切点写两个 expression 是因为：方法上标注单个 {@code @RateLimit} 时，
     * 运行时实际能查到的是该注解本身；标注多个时，JVM 会把它折叠成容器注解
     * {@code @RateLimit.Container}。两种形态都必须匹配，否则多规则场景会漏拦。</p>
     *
     * @return 目标方法返回值；被限流时返回降级方法结果，或抛出限流异常
     */
    @Around("@annotation(com.manbo.common.annotation.RateLimit) || " +
            "@annotation(com.manbo.common.annotation.RateLimit.Container)")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        // 类名 + 方法名用于生成限流键，天然按"接口粒度"隔离
        String className = method.getDeclaringClass().getSimpleName();
        String methodName = method.getName();

        // 可重复注解在此展开为数组；即使只标了一条，这里也是长度 1 的数组
        RateLimit[] rules = method.getAnnotationsByType(RateLimit.class);
        if (rules.length == 0) {
            // 切点匹配到了但取不到注解，多半是代理方法签名与注解声明类不一致；
            // 此时放行并留痕，避免因框架细节把正常请求全部拒掉
            log.warn("@RateLimit 未解析到规则，已放行: {}.{}", className, methodName);
            return joinPoint.proceed();
        }

        // 键、规则上下文、超时预算只依赖注解，循环外计算一次
        List<Object> keysList = new ArrayList<>(rules.length);
        List<RateLimitContext> contexts = new ArrayList<>(rules.length);
        // 整体等待预算取各规则 timeout 的最大值：只要还有一条规则在等，本次请求就继续等
        long timeoutBudgetMs = 0L;
        for (RateLimit rule : rules) {
            String key = generateKey(className, methodName, rule.dimension());
            keysList.add(key);
            contexts.add(new RateLimitContext(rule, key));
            timeoutBudgetMs = Math.max(timeoutBudgetMs, calculateIntervalMs(rule.timeout(), rule.timeUnit()));
        }

        // timeout 为 0 时，deadline 就是当前时刻，首次扣减失败后不再重试
        long deadline = System.currentTimeMillis() + timeoutBudgetMs;

        while (true) {
            // 每次尝试都必须重新取时间戳和请求标识：
            // 时间戳决定滑动窗口边界；标识是 zset 的成员，复用会覆盖上一次的令牌记录
            long nowMs = System.currentTimeMillis();
            ScriptResult result = executeRateLimitScript(keysList, buildArgs(nowMs, rules));

            if (result.passed()) {
                return joinPoint.proceed();
            }

            long remaining = deadline - nowMs;
            // 预算耗尽，或线程被中断（如容器关闭）时不再等待，直接走拒绝逻辑
            if (remaining <= 0 || !sleepQuietly(Math.min(result.waitMs(), remaining))) {
                RateLimitContext failedContext = resolveFailedContext(result.code(), contexts);
                return handleRateLimitExceeded(joinPoint, failedContext.rule(), failedContext.key());
            }
            // 睡醒后回到循环顶部重新检查：期间其他请求可能已消耗掉刚释放的令牌
        }
    }

    /**
     * 按脚本约定的参数布局组装 ARGV。
     *
     * <p>布局：{@code [nowMs, requestId, ruleCount, (permits, intervalMs, count) * N]}。
     * 每次重试都要用全新的时间戳与请求标识，故不能提前算好后复用。</p>
     *
     * @return 直接作为 {@code EVALSHA} 可变参数的 ARGV 数组
     */
    private Object[] buildArgs(long nowMs, RateLimit[] rules) {
        List<Object> args = new ArrayList<>(3 + rules.length * 3);
        args.add(String.valueOf(nowMs));                    // ARGV[1] 当前时间戳（毫秒）
        args.add(UUID.randomUUID().toString());             // ARGV[2] 请求唯一标识
        args.add(String.valueOf(rules.length));             // ARGV[3] 规则数量
        for (RateLimit rule : rules) {
            args.add(String.valueOf(1));                    // 申请令牌数：每次请求固定消耗 1 个
            args.add(String.valueOf(calculateIntervalMs(rule.interval(), rule.timeUnit())));
            args.add(String.valueOf(rule.count()));         // 窗口内允许的令牌总数
        }
        return args.toArray();
    }

    /**
     * 执行限流脚本。
     *
     * @return 脚本返回的 {@code {code, waitMs}}：code 为 1 表示放行，{@code -i} 表示第 i 条规则不足
     */
    private ScriptResult executeRateLimitScript(List<Object> keysList, Object[] args) {
        List<Object> raw = evalScript(keysList, args);
        if (raw == null || raw.size() < 2) {
            log.warn("限流脚本返回值格式异常: {}", raw);
            return new ScriptResult(null, 0L);
        }
        Long code = convertToLong(raw.get(0));
        Long waitMs = convertToLong(raw.get(1));
        return new ScriptResult(code, waitMs == null ? 0L : waitMs);
    }

    /**
     * 调用 EVALSHA，并在脚本缓存丢失时自动重载重试。
     *
     * @return Lua 返回的数组，形如 {@code [code, waitMs]}
     */
    private List<Object> evalScript(List<Object> keysList, Object[] args) {
        try {
            return rScript.evalSha(
                    RScript.Mode.READ_WRITE,   // 脚本内含写操作，必须走主节点
                    luaScriptSha,
                    RScript.ReturnType.LIST,   // 脚本返回 table，按数组解析
                    keysList,
                    args
            );
        } catch (org.redisson.client.RedisException e) {
            // Redis 重启后脚本缓存丢失，重新加载并重试
            if (e.getMessage() != null && e.getMessage().contains("NOSCRIPT")) {
                loadScript();
                return rScript.evalSha(
                        RScript.Mode.READ_WRITE,
                        luaScriptSha,
                        RScript.ReturnType.LIST,
                        keysList,
                        args
                );
            }
            // 其他 Redis 异常向上抛出（注意：当前策略下 Redis 故障会直接导致接口报错）
            throw e;
        }
    }

    /**
     * 根据脚本返回值定位失败的规则。
     *
     * <p>约定：返回 {@code -i} 表示第 i 条规则不满足（Lua 数组从 1 开始），
     * 故 0-based 下标为 {@code |code| - 1}。返回值异常（如 null、0）时兜底取第一条，
     * 保证外层的 fallback 与日志至少有据可依。</p>
     */
    private RateLimitContext resolveFailedContext(Long code, List<RateLimitContext> contexts) {
        if (code != null && code < 0) {
            // Math.min 防止 Lua 吐出的下标越界；-1 的偏移来自 Lua 的 1-based 索引
            int failedIndex = (int) Math.min(Math.abs(code) - 1, contexts.size() - 1L);
            if (failedIndex >= 0) {
                return contexts.get(failedIndex);
            }
        }
        return contexts.getFirst();
    }

    /**
     * 在等待预算内短暂休眠，睡眠时长由脚本给出的建议值决定。
     *
     * <p>注意这是阻塞式等待，占用的是 Web 请求线程，故 {@code timeout} 不宜设置过大
     * （建议不超过几百毫秒），否则高并发下会拖住容器线程池。</p>
     *
     * @return {@code false} 表示线程被中断，调用方应停止重试
     */
    private boolean sleepQuietly(long millis) {
        try {
            Thread.sleep(Math.max(1L, millis));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 把注解上的"时间窗口 + 单位"折算为毫秒，作为 Lua 的滑动窗口长度。
     * <p>{@code timeout} 复用同一套单位换算。
     */
    private long calculateIntervalMs(long interval, RateLimit.TimeUnit unit) {
        return switch (unit) {
            case MILLISECONDS -> interval;
            case SECONDS -> interval * 1000;
            case MINUTES -> interval * 60 * 1000;
            case HOURS -> interval * 3600 * 1000;
            case DAYS -> interval * 86400 * 1000;
        };
    }

    /**
     * 兼容 Redisson 可能返回的多种数值形态：Lua 数字通常回到 Long/Integer，
     * 某些编码器下也可能是 String。
     *
     * @return 无法解析时返回 null，由调用方按"未通过"处理
     */
    private Long convertToLong(Object obj) {
        if (obj instanceof Number n) {
            return n.longValue();
        }
        if (obj instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException _) {
                log.warn("无法将字符串转换为Long: {}", obj);
                return null;
            }
        }
        log.warn("不支持的对象类型转换为Long: {}", obj != null ? obj.getClass().getName() : "null");
        return null;
    }

    /**
     * 生成限流键。
     *
     * <p>键结构：{@code ratelimit:{类名:方法名}:维度:标识}。其中花括号包裹的部分是 Redis Cluster
     * 的 hash tag——集群模式下 Lua 脚本的多把 KEYS 必须落在同一个 slot，
     * 否则会抛 CROSSSLOT 错误。用"类名+方法名"作为 tag，既保证同方法的所有维度同 slot，
     * 又让不同方法可以分散到不同节点。</p>
     */
    private String generateKey(String className, String methodName, RateLimit.Dimension dimension) {
        String hashTag = "{" + className + ":" + methodName + "}";
        String keyPrefix = "ratelimit:" + hashTag;

        return switch (dimension) {
            case GLOBAL -> keyPrefix + ":global";
            case IP -> keyPrefix + ":ip:" + getClientIp();
            case USER -> keyPrefix + ":user:" + getCurrentUserId();
        };
    }

    /**
     * 限流触发后的处理：优先走降级方法，没有则抛出限流异常。
     *
     * @param rateLimit 触发的那条规则（用于读取 fallback 配置与日志信息）
     * @param key       触发的那条规则对应的 Redis 键
     */
    private Object handleRateLimitExceeded(ProceedingJoinPoint joinPoint, RateLimit rateLimit, String key) {
        String methodName = joinPoint.getSignature().getName();

        if (rateLimit.fallback() != null && !rateLimit.fallback().isEmpty()) {
            try {
                Method fallbackMethod = findFallbackMethod(joinPoint, rateLimit.fallback());
                if (fallbackMethod != null) {
                    log.debug("限流触发，执行降级方法: {}.{} -> {}",
                            joinPoint.getTarget().getClass().getSimpleName(),
                            methodName,
                            rateLimit.fallback());
                    // 降级方法允许两种签名：与原方法参数一致，或完全无参
                    if (fallbackMethod.getParameterCount() > 0) {
                        return fallbackMethod.invoke(joinPoint.getTarget(), joinPoint.getArgs());
                    } else {
                        return fallbackMethod.invoke(joinPoint.getTarget());
                    }
                }
            } catch (Exception e) {
                // 降级方法本身出错时不让异常冒泡，继续走下面的统一拒绝逻辑
                log.error("降级方法执行失败: {}", rateLimit.fallback(), e);
            }
        }

        log.debug("限流触发，拒绝请求: key={}, count={} per {} {}",
                key, rateLimit.count(), rateLimit.interval(), rateLimit.timeUnit());
        throw new RateLimitExceededException("请求过于频繁，请稍后再试");
    }

    /**
     * 在目标类中查找降级方法。
     *
     * <p>查找顺序：先按"与原方法参数列表完全一致"匹配，再退化为无参方法。
     * 两者都找不到时返回 null，由调用方改为抛异常。</p>
     */
    private Method findFallbackMethod(ProceedingJoinPoint joinPoint, String fallbackName) {
        Class<?> targetClass = joinPoint.getTarget().getClass();
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Class<?>[] parameterTypes = signature.getParameterTypes();

        try {
            // 优先匹配参数列表一致的重载
            Method method = targetClass.getDeclaredMethod(fallbackName, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException e) {
            try {
                // 其次匹配无参版本
                Method method = targetClass.getDeclaredMethod(fallbackName);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ex) {
                log.warn("未找到降级方法: {}.{} (需无参或参数列表一致)",
                        targetClass.getSimpleName(), fallbackName);
                return null;
            }
        }
    }

    /**
     * 获取客户端 IP，按代理头优先级依次回退。
     *
     * <p>顺序对应常见部署链路：X-Forwarded-For（可能含多级代理）→ X-Real-IP →
     * Proxy-Client-IP → WL-Proxy-Client-IP → 直连地址。取 X-Forwarded-For 的
     * 第一段作为最初发起方。</p>
     *
     * <p>注意：这些头部均可由客户端伪造，IP 维度的限流只能防误用，防不住刻意绕过。</p>
     */
    private String getClientIp() {
        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            // 非 Web 线程（异步任务、定时任务）中调用时没有请求上下文
            return "unknown";
        }

        HttpServletRequest request = attributes.getRequest();
        String ip = request.getHeader("X-Forwarded-For");

        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("Proxy-Client-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("WL-Proxy-Client-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getRemoteAddr();
        }

        // X-Forwarded-For 可能是 "客户端IP, 代理1, 代理2"，取最左侧的真实客户端
        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }

        return ip != null ? ip : "unknown";
    }

    /**
     * 获取当前用户标识，优先取请求属性（由鉴权拦截器写入），其次取请求头。
     * <p>两者都取不到时归入 anonymous，意味着未登录请求会共享同一个限流桶。</p>
     */
    private String getCurrentUserId() {
        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return "anonymous";
        }

        HttpServletRequest request = attributes.getRequest();

        // 优先使用鉴权链路解析出的用户 id，避免信任客户端可伪造的头部
        Object userId = request.getAttribute("userId");
        if (userId != null) {
            return userId.toString();
        }

        userId = request.getHeader("X-User-Id");
        if (userId != null) {
            return userId.toString();
        }

        return "anonymous";
    }

    /**
     * 单条规则的执行上下文：记录规则本身与其 Redis 键，用于失败时定位。
     */
    private record RateLimitContext(RateLimit rule, String key) {
    }

    /**
     * 脚本返回值：{@code code} 为 1 表示放行、{@code -i} 表示第 i 条规则不足；
     * {@code waitMs} 为脚本建议的重试间隔（仅失败时有意义）。
     */
    private record ScriptResult(Long code, long waitMs) {

        /**
         * 是否放行
         */
        boolean passed() {
            return code != null && code > 0;
        }
    }
}
