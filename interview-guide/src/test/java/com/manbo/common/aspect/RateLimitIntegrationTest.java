package com.manbo.common.aspect;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.exception.ErrorCode;
import com.manbo.common.exception.RateLimitExceededException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.AopTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 限流功能集成测试
 *
 * <p>通过 Testcontainers 启动独立 Redis，避免依赖本地固定端口和残留数据。</p>
 *
 * <p>这里刻意不启动整个 Spring Boot 应用：限流切面只依赖 {@link RedissonClient}，
 * 用一个最小上下文（切面 + 被拦截的测试 Bean + {@code @EnableAspectJAutoProxy}）
 * 就能覆盖真实 AOP 代理、真实 Lua 脚本、真实 Redis 原子性，
 * 同时省掉数据库、Flyway、JWT 等与限流无关的启动成本。</p>
 *
 * <p>每个用例前 {@code FLUSHALL}，因此各用例的令牌状态互不干扰。</p>
 */
@DisplayName("限流功能集成测试")
@Testcontainers(disabledWithoutDocker = true)
class RateLimitIntegrationTest {

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:8.8.4"))
            .withExposedPorts(6379);

    private static RedissonClient redisson;
    private static AnnotationConfigApplicationContext context;
    /** 代理对象：业务调用必须走它，否则切面不生效 */
    private static LimitedService service;
    /** 目标对象：计数器字段挂在它身上，代理对象的同名字段永远是 null */
    private static LimitedService target;

    @BeforeAll
    static void startContext() {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        redisson = Redisson.create(config);

        context = new AnnotationConfigApplicationContext();
        context.registerBean(RedissonClient.class, () -> redisson);
        context.register(RateLimitAspect.class, AopConfig.class);
        context.refresh();

        service = context.getBean(LimitedService.class);
        target = AopTestUtils.getTargetObject(service);
        // 确认拿到的是代理对象，否则下面的断言全部会「因为没被拦截」而假绿
        assertThat(AopUtils.isAopProxy(service)).isTrue();
    }

    @AfterAll
    static void stopContext() {
        if (context != null) {
            context.close();
        }
        if (redisson != null) {
            redisson.shutdown();
        }
    }

    @BeforeEach
    void flushRedisAndResetCounters() {
        redisson.getKeys().flushall();
        target.resetCounters();
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ------------------------------------------------------------------ 基础限流

    @Test
    @DisplayName("全局维度：窗口内放行 count 次，超出抛 8001 且不再执行目标方法")
    void globalLimit_allowsUpToCountThenRejects() {
        assertThat(service.global()).isEqualTo("global");
        assertThat(service.global()).isEqualTo("global");

        assertThatThrownBy(service::global)
                .isInstanceOf(RateLimitExceededException.class)
                .satisfies(thrown -> assertThat(((RateLimitExceededException) thrown).getCode())
                        .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED.getCode()));

        // 被拒的第三次不能进到目标方法
        assertThat(target.globalCalls.get()).isEqualTo(2);
        assertThat(remainingTokens("global", "global")).isEqualTo(0.0);
        assertThat(permitRecords("global", "global")).isEqualTo(2);
    }

    @Test
    @DisplayName("限流键以「类名:方法名」为 hash tag，不同方法互不影响")
    void keys_useMethodScopedHashTag_andMethodsAreIsolated() {
        service.global();
        service.multi();

        // 两次调用共写入 6 个键：global 维度 2 个 + multi 的全局/IP 维度各 2 个
        // （multi 上的 IP 规则在无请求上下文时落到 unknown 桶）
        assertThat(redisson.getKeys().countExists(
                "ratelimit:{LimitedService:global}:global:value",
                "ratelimit:{LimitedService:global}:global:permits",
                "ratelimit:{LimitedService:multi}:global:value",
                "ratelimit:{LimitedService:multi}:global:permits",
                "ratelimit:{LimitedService:multi}:ip:unknown:value",
                "ratelimit:{LimitedService:multi}:ip:unknown:permits")).isEqualTo(6);
        // 库里没有别的键：hash tag 与维度后缀都严格符合约定
        assertThat(redisson.getKeys().count()).isEqualTo(6);

        // global 已用掉 1/2，multi 的全局桶（5 个）只用了 1 个 —— 方法之间互不串桶
        assertThat(remainingTokens("global", "global")).isEqualTo(1.0);
        assertThat(remainingTokens("multi", "global")).isEqualTo(4.0);
    }

    @Test
    @DisplayName("滑动窗口：窗口滑出后令牌自动归还")
    void slidingWindow_releasesTokensAfterInterval() throws InterruptedException {
        assertThat(service.onePerSecond()).isEqualTo("one");
        assertThatThrownBy(service::onePerSecond).isInstanceOf(RateLimitExceededException.class);

        // 窗口 1 秒，等它滑过去再试
        Thread.sleep(1300);

        assertThat(service.onePerSecond()).isEqualTo("one");
        assertThat(target.onePerSecondCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("并发：20 个线程同时抢 5 个令牌，恰好 5 个通过（Lua 原子性）")
    void concurrentRequests_neverExceedLimit() throws Exception {
        int threads = 20;
        int limit = 5;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger passed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        service.concurrent();
                        passed.incrementAndGet();
                    } catch (RateLimitExceededException e) {
                        rejected.incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(passed.get()).isEqualTo(limit);
        assertThat(rejected.get()).isEqualTo(threads - limit);
        // Redis 侧只有 5 条令牌记录，说明没有出现「检查通过但重复扣减」
        assertThat(permitRecords("concurrent", "global")).isEqualTo(limit);
        assertThat(remainingTokens("concurrent", "global")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Redis 脚本缓存被清空后，切面自动重新加载脚本")
    void scriptCacheLoss_isReloadedAutomatically() {
        assertThat(service.global()).isEqualTo("global");

        redisson.getScript(StringCodec.INSTANCE).scriptFlush();

        // 缓存丢失后仍要正常计数，而不是整体报错或整体放行
        assertThat(service.global()).isEqualTo("global");
        assertThatThrownBy(service::global).isInstanceOf(RateLimitExceededException.class);
        assertThat(target.globalCalls.get()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ 多规则原子性

    @Test
    @DisplayName("多规则：任一条不足即拒绝，且其他维度的令牌不被白白扣掉")
    void multipleRules_allMustPass_withoutPartialDeduction() {
        withClientIp("198.51.100.1");
        assertThat(service.multi()).isEqualTo("multi");
        assertThat(remainingTokens("multi", "global")).isEqualTo(4.0);
        assertThat(remainingTokens("multi", "ip:198.51.100.1")).isEqualTo(0.0);

        // 第二次被 IP 规则（count=1）拒绝
        assertThatThrownBy(service::multi).isInstanceOf(RateLimitExceededException.class);

        // 关键断言：全局桶没有被这次失败的请求扣减
        assertThat(remainingTokens("multi", "global")).isEqualTo(4.0);
        assertThat(permitRecords("multi", "global")).isEqualTo(1);
        assertThat(target.multiCalls.get()).isEqualTo(1);

        // 换 IP 后全局桶仍有余量，请求可以正常放行
        withClientIp("198.51.100.2");
        assertThat(service.multi()).isEqualTo("multi");
        assertThat(remainingTokens("multi", "global")).isEqualTo(3.0);
        assertThat(remainingTokens("multi", "ip:198.51.100.2")).isEqualTo(0.0);
        assertThat(target.multiCalls.get()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ 维度隔离

    @Test
    @DisplayName("IP 维度：按客户端 IP 分桶，X-Forwarded-For 多级代理取最左侧")
    void ipDimension_isolatesBucketsPerClientIp() {
        withClientIp("203.0.113.1");
        service.ip();
        service.ip();
        assertThatThrownBy(service::ip).isInstanceOf(RateLimitExceededException.class);
        assertThat(remainingTokens("ip", "ip:203.0.113.1")).isEqualTo(0.0);

        // 另一个 IP 是独立的桶
        withClientIp("203.0.113.2");
        assertThat(service.ip()).isEqualTo("ip");
        assertThat(remainingTokens("ip", "ip:203.0.113.2")).isEqualTo(1.0);

        // 多级代理链：取最左侧真实客户端，与直连同一 IP 共享桶
        withClientIp("203.0.113.1, 10.0.0.1, 10.0.0.2");
        assertThatThrownBy(service::ip).isInstanceOf(RateLimitExceededException.class);
        assertThat(redisson.getKeys().countExists("ratelimit:{LimitedService:ip}:ip:10.0.0.1:value"))
                .isZero();
    }

    @Test
    @DisplayName("IP 维度：非 Web 线程没有请求上下文时落到 unknown 桶")
    void ipDimension_withoutRequestContext_usesUnknownBucket() {
        RequestContextHolder.resetRequestAttributes();

        service.ip();
        service.ip();
        assertThatThrownBy(service::ip).isInstanceOf(RateLimitExceededException.class);
        assertThat(remainingTokens("ip", "ip:unknown")).isEqualTo(0.0);
    }

    @Test
    @DisplayName("用户维度：请求属性优先于请求头，都没有则归入 anonymous")
    void userDimension_prefersRequestAttribute_thenHeader_thenAnonymous() {
        // 1) 鉴权链路写入的 userId 属性优先，忽略可伪造的请求头
        MockHttpServletRequest withAttribute = new MockHttpServletRequest();
        withAttribute.setAttribute("userId", 1L);
        withAttribute.addHeader("X-User-Id", "999");
        bind(withAttribute);

        service.user();
        service.user();
        assertThatThrownBy(service::user).isInstanceOf(RateLimitExceededException.class);
        assertThat(remainingTokens("user", "user:1")).isEqualTo(0.0);
        assertThat(redisson.getKeys().countExists("ratelimit:{LimitedService:user}:user:999:value"))
                .isZero();

        // 2) 没有属性时退到请求头
        MockHttpServletRequest withHeader = new MockHttpServletRequest();
        withHeader.addHeader("X-User-Id", "999");
        bind(withHeader);

        assertThat(service.user()).isEqualTo("user");
        assertThat(remainingTokens("user", "user:999")).isEqualTo(1.0);

        // 3) 两者都没有：未登录请求共享 anonymous 桶
        RequestContextHolder.resetRequestAttributes();
        assertThat(service.user()).isEqualTo("user");
        assertThat(remainingTokens("user", "user:anonymous")).isEqualTo(1.0);
    }

    // ------------------------------------------------------------------ 等待预算

    @Test
    @DisplayName("timeout 预算内等到令牌：阻塞约一个窗口后放行")
    void timeout_waitsForTokenWithinBudget() {
        assertThat(service.waitable()).isEqualTo("wait");

        long startNanos = System.nanoTime();
        assertThat(service.waitable()).isEqualTo("wait");
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

        // 窗口 1 秒、预算 3 秒：必须真的等过窗口，而不是立刻放行或立刻拒绝
        assertThat(elapsedMs).isBetween(500L, 3000L);
        assertThat(target.waitableCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("timeout 预算不足：等满预算后仍拿不到令牌则拒绝")
    void timeout_exceedingBudget_rejectsAfterWaiting() {
        assertThat(service.impatient()).isEqualTo("impatient");

        long startNanos = System.nanoTime();
        assertThatThrownBy(service::impatient).isInstanceOf(RateLimitExceededException.class);
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

        // 窗口 5 秒、预算 1 秒：等满 1 秒就放弃，而不是睡满 5 秒
        assertThat(elapsedMs).isBetween(800L, 2500L);
        assertThat(target.impatientCalls.get()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 降级

    @Test
    @DisplayName("降级：无参降级方法被调用，目标方法不再执行")
    void fallback_withoutArgs_isInvokedAndTargetSkipped() {
        assertThat(service.withNoArgFallback()).isEqualTo("target");

        assertThat(service.withNoArgFallback()).isEqualTo("fallback");
        assertThat(target.noArgFallbackCalls.get()).isEqualTo(1);
        assertThat(target.withNoArgFallbackCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("降级：与原方法参数列表一致的降级方法能拿到原始入参")
    void fallback_withSameSignature_receivesOriginalArguments() {
        assertThat(service.withArgFallbackTarget("alice")).isEqualTo("target:alice");

        assertThat(service.withArgFallbackTarget("alice")).isEqualTo("fallback:alice");
        // 参数一致的降级方法被调用；同名但参数不一致的重载不能被误选
        assertThat(target.withArgFallbackCalls.get()).isEqualTo(1);
        assertThat(target.withArgFallbackWrongCalls.get()).isZero();
        assertThat(target.withArgFallbackTargetCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("降级：配置的降级方法不存在时退回限流异常")
    void fallback_missingMethod_fallsBackToRateLimitException() {
        assertThat(service.withMissingFallback()).isEqualTo("target");

        assertThatThrownBy(service::withMissingFallback)
                .isInstanceOf(RateLimitExceededException.class);
        assertThat(target.withMissingFallbackCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("降级：降级方法自身抛异常时不让异常冒泡，退回限流异常")
    void fallback_throwingMethod_fallsBackToRateLimitException() {
        assertThat(service.withBrokenFallback()).isEqualTo("target");

        assertThatThrownBy(service::withBrokenFallback)
                .isInstanceOf(RateLimitExceededException.class);
        assertThat(target.brokenFallbackCalls.get()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 辅助方法

    /**
     * 读取某个维度桶的剩余令牌数；键不存在时返回 null。
     */
    private static Double remainingTokens(String method, String dimensionSuffix) {
        String raw = redisson.<String>getBucket(valueKey(method, dimensionSuffix), StringCodec.INSTANCE).get();
        return raw == null ? null : Double.valueOf(raw);
    }

    /**
     * 读取某个维度桶的令牌记录条数（即窗口内已消耗的请求数）。
     */
    private static int permitRecords(String method, String dimensionSuffix) {
        return redisson.getScoredSortedSet(permitsKey(method, dimensionSuffix), StringCodec.INSTANCE).size();
    }

    private static String valueKey(String method, String dimensionSuffix) {
        return "ratelimit:{LimitedService:" + method + "}:" + dimensionSuffix + ":value";
    }

    private static String permitsKey(String method, String dimensionSuffix) {
        return "ratelimit:{LimitedService:" + method + "}:" + dimensionSuffix + ":permits";
    }

    private static void withClientIp(String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", forwardedFor);
        bind(request);
    }

    private static void bind(MockHttpServletRequest request) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    // ------------------------------------------------------------------ 测试夹具

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class AopConfig {

        @Bean
        LimitedService limitedService() {
            return new LimitedService();
        }
    }

    /**
     * 被限流切面拦截的目标类：每个方法对应一种待验证的规则组合。
     *
     * <p>方法必须是 public 且类非 final，才能被 CGLIB 代理拦截。</p>
     */
    static class LimitedService {

        final AtomicInteger globalCalls = new AtomicInteger();
        final AtomicInteger ipCalls = new AtomicInteger();
        final AtomicInteger userCalls = new AtomicInteger();
        final AtomicInteger multiCalls = new AtomicInteger();
        final AtomicInteger onePerSecondCalls = new AtomicInteger();
        final AtomicInteger concurrentCalls = new AtomicInteger();
        final AtomicInteger waitableCalls = new AtomicInteger();
        final AtomicInteger impatientCalls = new AtomicInteger();
        final AtomicInteger withNoArgFallbackCalls = new AtomicInteger();
        final AtomicInteger noArgFallbackCalls = new AtomicInteger();
        final AtomicInteger withArgFallbackTargetCalls = new AtomicInteger();
        final AtomicInteger withArgFallbackCalls = new AtomicInteger();
        final AtomicInteger withArgFallbackWrongCalls = new AtomicInteger();
        final AtomicInteger withMissingFallbackCalls = new AtomicInteger();
        final AtomicInteger withBrokenFallbackCalls = new AtomicInteger();
        final AtomicInteger brokenFallbackCalls = new AtomicInteger();

        void resetCounters() {
            globalCalls.set(0);
            ipCalls.set(0);
            userCalls.set(0);
            multiCalls.set(0);
            onePerSecondCalls.set(0);
            concurrentCalls.set(0);
            waitableCalls.set(0);
            impatientCalls.set(0);
            withNoArgFallbackCalls.set(0);
            noArgFallbackCalls.set(0);
            withArgFallbackTargetCalls.set(0);
            withArgFallbackCalls.set(0);
            withArgFallbackWrongCalls.set(0);
            withMissingFallbackCalls.set(0);
            withBrokenFallbackCalls.set(0);
            brokenFallbackCalls.set(0);
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 2, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String global() {
            globalCalls.incrementAndGet();
            return "global";
        }

        @RateLimit(dimension = RateLimit.Dimension.IP, count = 2, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String ip() {
            ipCalls.incrementAndGet();
            return "ip";
        }

        @RateLimit(dimension = RateLimit.Dimension.USER, count = 2, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String user() {
            userCalls.incrementAndGet();
            return "user";
        }

        /**
         * 全局 5 个 + 单 IP 1 个：用来验证多规则「要么全扣、要么全不扣」。
         */
        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        @RateLimit(dimension = RateLimit.Dimension.IP, count = 1, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String multi() {
            multiCalls.incrementAndGet();
            return "multi";
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 1,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String onePerSecond() {
            onePerSecondCalls.incrementAndGet();
            return "one";
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String concurrent() {
            concurrentCalls.incrementAndGet();
            return "concurrent";
        }

        /**
         * 窗口 1 秒、等待预算 3 秒：预算足够等到令牌。
         */
        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 1, timeout = 3,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String waitable() {
            waitableCalls.incrementAndGet();
            return "wait";
        }

        /**
         * 窗口 5 秒、等待预算 1 秒：预算不够，必然拒绝。
         */
        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 5, timeout = 1,
                timeUnit = RateLimit.TimeUnit.SECONDS)
        public String impatient() {
            impatientCalls.incrementAndGet();
            return "impatient";
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS, fallback = "noArgFallback")
        public String withNoArgFallback() {
            withNoArgFallbackCalls.incrementAndGet();
            return "target";
        }

        public String noArgFallback() {
            noArgFallbackCalls.incrementAndGet();
            return "fallback";
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS, fallback = "withArgFallback")
        public String withArgFallbackTarget(String name) {
            withArgFallbackTargetCalls.incrementAndGet();
            return "target:" + name;
        }

        public String withArgFallback(String name) {
            withArgFallbackCalls.incrementAndGet();
            return "fallback:" + name;
        }

        public String withArgFallback(String name, String unused) {
            // 故意与原方法参数列表不一致：验证切面按「参数一致 → 无参」顺序查找，
            // 且这个重载不会被误当成匹配的降级方法
            withArgFallbackWrongCalls.incrementAndGet();
            return "wrong:" + name;
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS, fallback = "doesNotExist")
        public String withMissingFallback() {
            withMissingFallbackCalls.incrementAndGet();
            return "target";
        }

        @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 1, interval = 10,
                timeUnit = RateLimit.TimeUnit.SECONDS, fallback = "brokenFallback")
        public String withBrokenFallback() {
            withBrokenFallbackCalls.incrementAndGet();
            return "target";
        }

        public String brokenFallback() {
            brokenFallbackCalls.incrementAndGet();
            throw new IllegalStateException("降级方法故意抛异常");
        }
    }
}
