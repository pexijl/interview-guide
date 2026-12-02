package com.manbo.common.log;

import ch.qos.logback.classic.pattern.ThrowableProxyConverter;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;

/**
 * 只输出异常类型、栈帧、cause 链，丢弃所有 message。
 * 在 logback-spring.xml 中注册为 %safex 使用。
 */
public class TypeOnlyThrowableConverter extends ThrowableProxyConverter {

    @Override
    protected String throwableProxyToString(IThrowableProxy tp) {
        return super.throwableProxyToString(TypeOnlyProxy.wrap(tp));
    }

    /**
     * 把 message 置空，其余字段原样委托给对方 proxy。
     */
    static final class TypeOnlyProxy implements IThrowableProxy {

        private final IThrowableProxy delegate;

        private TypeOnlyProxy(IThrowableProxy delegate) {
            this.delegate = delegate;
        }

        static IThrowableProxy wrap(IThrowableProxy proxy) {
            return proxy == null ? null : new TypeOnlyProxy(proxy);
        }

        /**
         * 关键：用类名顶替整行首行，从而不输出原始 message。
         * 顺带也屏蔽了自定义 toString() 覆盖（getOverridingMessage 的非 null 来源）。
         */
        @Override
        public String getOverridingMessage() {
            return delegate.getClassName();
        }

        @Override
        public String getMessage() {
            return null;
        }

        @Override
        public String getClassName() {
            return delegate.getClassName();
        }

        @Override
        public StackTraceElementProxy[] getStackTraceElementProxyArray() {
            return delegate.getStackTraceElementProxyArray();
        }

        @Override
        public int getCommonFrames() {
            return delegate.getCommonFrames();
        }

        @Override
        public IThrowableProxy getCause() {
            return wrap(delegate.getCause());
        }

        /**
         * 必须逐层包装，否则 suppressed 异常会带着原始 message 打出来。
         */
        @Override
        public IThrowableProxy[] getSuppressed() {
            IThrowableProxy[] raw = delegate.getSuppressed();
            if (raw == null) {
                return null;
            }
            IThrowableProxy[] wrapped = new IThrowableProxy[raw.length];
            for (int i = 0; i < raw.length; i++) {
                wrapped[i] = wrap(raw[i]);
            }
            return wrapped;
        }

        @Override
        public boolean isCyclic() {
            return delegate.isCyclic();
        }
    }
}
