package com.manbo.infrastructure.ai.runtime;

import com.manbo.infrastructure.ai.port.AiUserContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AiUserScope} 单元测试。
 *
 * <p>全程不打桩：用 {@link AiUserScope#runWithUserId} / {@link AiUserScope#callWithUserId}
 * 真正绑定 {@link ScopedValue}，用 {@link AiUserScope#USER_ID} 直接验证绑定状态。
 *
 * <p>关键契约：
 * <ul>
 *   <li>未绑定时 {@code currentUserId()} 返回 {@code null} 而非抛异常；</li>
 *   <li>{@code userId} 为 {@code null} 时两个入口都<strong>不建立作用域</strong>，直接执行动作
 *       （规避 {@code ScopedValue.where} 对 null 值的 NPE）；</li>
 *   <li>作用域退出（含动作抛异常）后绑定必然被清理；嵌套时内层覆盖外层、退出后恢复外层；</li>
 *   <li>绑定<strong>不会</strong>传递到普通新线程（仅结构化并发才继承）。</li>
 * </ul>
 */
@DisplayName("异步线程用户 ID 作用域")
class AiUserScopeTest {

    // ------------------------------------------------------------------ currentUserId

    @Nested
    @DisplayName("currentUserId")
    class CurrentUserId {

        @Test
        @DisplayName("未绑定时返回 null")
        void shouldReturnNullWhenUnbound() {
            assertThat(AiUserScope.USER_ID.isBound()).isFalse();
            assertThat(AiUserScope.currentUserId()).isNull();
        }

        @Test
        @DisplayName("绑定后返回作用域中的用户 ID")
        void shouldReturnBoundUserId() {
            Long seen = AiUserScope.callWithUserId(42L, AiUserScope::currentUserId);

            assertThat(seen).isEqualTo(42L);
        }

        @Test
        @DisplayName("USER_ID 可被外部直接绑定")
        void shouldExposeDirectlyBindableScopedValue() {
            assertThat(AiUserScope.USER_ID.isBound()).isFalse();

            Long seen = ScopedValue.where(AiUserScope.USER_ID, 5L).call(() -> AiUserScope.currentUserId());

            assertThat(seen).isEqualTo(5L);
            assertThat(AiUserScope.USER_ID.isBound()).isFalse();
        }

        @Test
        @DisplayName("支持绑定 0 与负数等非正数 ID")
        void shouldReturnNonPositiveIdsAsIs() {
            assertThat(AiUserScope.callWithUserId(0L, AiUserScope::currentUserId)).isZero();
            assertThat(AiUserScope.callWithUserId(-7L, AiUserScope::currentUserId)).isEqualTo(-7L);
        }
    }

    // ------------------------------------------------------------------ runWithUserId

    @Nested
    @DisplayName("runWithUserId")
    class RunWithUserId {

        @Test
        @DisplayName("执行传入动作并在作用域内绑定用户 ID")
        void shouldRunActionWithBoundUserId() {
            AtomicBoolean executed = new AtomicBoolean();
            AtomicReference<Long> seen = new AtomicReference<>();

            AiUserScope.runWithUserId(42L, () -> {
                executed.set(true);
                seen.set(AiUserScope.currentUserId());
            });

            assertThat(executed).isTrue();
            assertThat(seen.get()).isEqualTo(42L);
        }

        @Test
        @DisplayName("userId 为 null 时执行动作但不建立绑定")
        void shouldRunActionWithoutBindingWhenUserIdIsNull() {
            AtomicBoolean executed = new AtomicBoolean();
            AtomicReference<Long> seen = new AtomicReference<>(-1L);

            AiUserScope.runWithUserId(null, () -> {
                executed.set(true);
                seen.set(AiUserScope.currentUserId());
            });

            assertThat(executed).isTrue();
            assertThat(seen.get()).isNull();
        }

        @Test
        @DisplayName("作用域结束后绑定失效")
        void shouldUnbindAfterRun() {
            AiUserScope.runWithUserId(42L, () -> assertThat(AiUserScope.currentUserId()).isEqualTo(42L));

            assertThat(AiUserScope.currentUserId()).isNull();
        }

        @Test
        @DisplayName("嵌套作用域内层覆盖外层，退出后恢复外层")
        void shouldSupportNestedScopes() {
            AiUserScope.runWithUserId(1L, () -> {
                assertThat(AiUserScope.currentUserId()).isEqualTo(1L);

                AiUserScope.runWithUserId(2L, () -> assertThat(AiUserScope.currentUserId()).isEqualTo(2L));

                assertThat(AiUserScope.currentUserId()).isEqualTo(1L);
            });

            assertThat(AiUserScope.currentUserId()).isNull();
        }

        @Test
        @DisplayName("动作抛出异常时原样向外传播")
        void shouldPropagateExceptionFromAction() {
            IllegalStateException boom = new IllegalStateException("boom");

            assertThatThrownBy(() -> AiUserScope.runWithUserId(42L, () -> {
                throw boom;
            })).isSameAs(boom);
        }

        @Test
        @DisplayName("动作抛异常后绑定同样被清理")
        void shouldUnbindAfterActionThrows() {
            assertThatThrownBy(() -> AiUserScope.runWithUserId(42L, () -> {
                throw new IllegalStateException("boom");
            })).isInstanceOf(IllegalStateException.class);

            assertThat(AiUserScope.currentUserId()).isNull();
        }

        @Test
        @DisplayName("绑定不会传递到普通新线程")
        void shouldNotInheritBindingInPlainThread() throws InterruptedException {
            AtomicReference<Long> seenInChild = new AtomicReference<>(-1L);
            Thread child = new Thread(() -> seenInChild.set(AiUserScope.currentUserId()));

            AiUserScope.runWithUserId(7L, child::start);
            child.join();

            assertThat(seenInChild.get()).isNull();
        }
    }

    // ------------------------------------------------------------------ callWithUserId

    @Nested
    @DisplayName("callWithUserId")
    class CallWithUserId {

        @Test
        @DisplayName("返回动作结果并在作用域内绑定用户 ID")
        void shouldReturnSupplierResultWithBinding() {
            String result = AiUserScope.callWithUserId(42L, () -> "user-" + AiUserScope.currentUserId());

            assertThat(result).isEqualTo("user-42");
        }

        @Test
        @DisplayName("userId 为 null 时返回动作结果但不建立绑定")
        void shouldReturnSupplierResultWithoutBindingWhenUserIdIsNull() {
            String result = AiUserScope.callWithUserId(null, () -> "user-" + AiUserScope.currentUserId());

            assertThat(result).isEqualTo("user-null");
        }

        @Test
        @DisplayName("支持任意返回类型")
        void shouldPreserveReturnType() {
            Long id = AiUserScope.callWithUserId(1L, AiUserScope::currentUserId);
            Boolean bound = AiUserScope.callWithUserId(1L, () -> AiUserScope.USER_ID.isBound());

            assertThat(id).isEqualTo(1L);
            assertThat(bound).isTrue();
        }

        @Test
        @DisplayName("作用域结束后绑定失效")
        void shouldUnbindAfterCall() {
            AiUserScope.callWithUserId(42L, AiUserScope::currentUserId);

            assertThat(AiUserScope.currentUserId()).isNull();
        }

        @Test
        @DisplayName("嵌套调用内层覆盖外层，退出后恢复外层")
        void shouldSupportNestedScopes() {
            String result = AiUserScope.callWithUserId(1L, () -> {
                String outer = "outer=" + AiUserScope.currentUserId();
                String inner = AiUserScope.callWithUserId(2L, () -> "inner=" + AiUserScope.currentUserId());
                return outer + "," + inner + ",restored=" + AiUserScope.currentUserId();
            });

            assertThat(result).isEqualTo("outer=1,inner=2,restored=1");
        }

        @Test
        @DisplayName("动作抛出异常时原样向外传播")
        void shouldPropagateExceptionFromSupplier() {
            IllegalStateException boom = new IllegalStateException("boom");

            assertThatThrownBy(() -> AiUserScope.callWithUserId(42L, () -> {
                throw boom;
            })).isSameAs(boom);
        }

        @Test
        @DisplayName("动作抛异常后绑定同样被清理")
        void shouldUnbindAfterSupplierThrows() {
            assertThatThrownBy(() -> AiUserScope.callWithUserId(42L, () -> {
                throw new IllegalStateException("boom");
            })).isInstanceOf(IllegalStateException.class);

            assertThat(AiUserScope.currentUserId()).isNull();
        }
    }

    // ------------------------------------------------------------------ parseUserIdOrSystem

    @Nested
    @DisplayName("parseUserIdOrSystem")
    class ParseUserIdOrSystem {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t\n", "0", "-1", "-999", "abc", "1.5", "12a",
                "9223372036854775808", "9999999999999999999999"})
        @DisplayName("空值、空白、非数字、非正数或溢出时返回 SYSTEM_OWNER_KEY")
        void shouldFallbackToSystemKey(String raw) {
            assertThat(AiUserScope.parseUserIdOrSystem(raw)).isEqualTo(AiUserContext.SYSTEM_OWNER_KEY);
        }

        @ParameterizedTest
        @CsvSource({"1,1", "123,123", "+7,7", "9223372036854775807,9223372036854775807"})
        @DisplayName("合法正整数返回解析值")
        void shouldParseValidUserId(String raw, long expected) {
            assertThat(AiUserScope.parseUserIdOrSystem(raw)).isEqualTo(expected);
        }

        @Test
        @DisplayName("首尾空白被 trim 后正常解析")
        void shouldTrimBeforeParsing() {
            assertThat(AiUserScope.parseUserIdOrSystem("  123  ")).isEqualTo(123L);
            assertThat(AiUserScope.parseUserIdOrSystem("\t42\n")).isEqualTo(42L);
        }

        @Test
        @DisplayName("SYSTEM_OWNER_KEY 即 0")
        void shouldUseZeroAsSystemKey() {
            assertThat(AiUserContext.SYSTEM_OWNER_KEY).isZero();
            assertThat(AiUserScope.parseUserIdOrSystem(null)).isZero();
        }

        @Test
        @DisplayName("解析结果始终为正数或 SYSTEM_OWNER_KEY")
        void shouldNeverReturnNegative() {
            for (String raw : new String[]{null, "", "  ", "0", "-1", "-999", "abc", "1.5", "42"}) {
                assertThat(AiUserScope.parseUserIdOrSystem(raw))
                        .as("raw=%s", raw)
                        .isGreaterThanOrEqualTo(AiUserContext.SYSTEM_OWNER_KEY);
            }
        }
    }

    // ------------------------------------------------------------------ 工具类契约

    @Nested
    @DisplayName("工具类契约")
    class UtilityClassContract {

        @Test
        @DisplayName("类为 final 且构造器私有，不可实例化")
        void shouldNotBeInstantiable() throws NoSuchMethodException {
            Constructor<AiUserScope> constructor = AiUserScope.class.getDeclaredConstructor();

            assertThat(Modifier.isFinal(AiUserScope.class.getModifiers())).isTrue();
            assertThat(Modifier.isPrivate(constructor.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("USER_ID 默认未绑定")
        void shouldExposeUnboundScopedValueByDefault() {
            assertThat(AiUserScope.USER_ID).isNotNull();
            assertThat(AiUserScope.USER_ID.isBound()).isFalse();
        }
    }
}
