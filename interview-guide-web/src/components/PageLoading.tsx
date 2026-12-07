interface PageLoadingProps {
    /** 最小高度，默认占满半屏，避免内容区抖动 */
    minHeightClassName?: string;
}

/**
 * 路由级懒加载的统一 loading 占位。
 * Suspense 边界下沉到 Layout 的 Outlet 外层后，切换页面只会替换内容区。
 */
export function PageLoading({minHeightClassName = 'min-h-[50vh]'}: PageLoadingProps) {
    return (
        <div className={`flex items-center justify-center ${minHeightClassName}`}>
            <div
                className="w-10 h-10 border-3 border-slate-200 border-t-primary-500 rounded-full animate-spin"
                role="status"
                aria-live="polite"
                aria-label="页面加载中"
            />
        </div>
    );
}

export default PageLoading;
