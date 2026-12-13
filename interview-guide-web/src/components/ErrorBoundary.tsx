import {Component, type ErrorInfo, type ReactNode} from 'react';

interface ErrorBoundaryProps {
    children: ReactNode;
}

interface ErrorBoundaryState {
    hasError: boolean;
    message: string;
    isChunkError: boolean;
}

/** 懒加载 chunk 加载失败的典型报错（发版后旧 hash 404、弱网中断等） */
const CHUNK_ERROR_PATTERN =
    /Failed to fetch dynamically imported module|Importing a module script failed|error loading dynamically imported module|ChunkLoadError/i;

/**
 * 全局错误边界：兜住路由懒加载失败与渲染期异常，避免整页白屏。
 * 放在 Suspense 外层，chunk 加载失败时可提示并让用户重新加载。
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
    state: ErrorBoundaryState = {
        hasError: false,
        message: '',
        isChunkError: false,
    };

    static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
        const message = error instanceof Error ? error.message : String(error);
        return {
            hasError: true,
            message,
            isChunkError: CHUNK_ERROR_PATTERN.test(message),
        };
    }

    componentDidCatch(error: unknown, errorInfo: ErrorInfo): void {
        console.error('[ErrorBoundary] 页面渲染异常', error, errorInfo.componentStack);
    }

    handleReload = (): void => {
        window.location.reload();
    };

    handleRetry = (): void => {
        this.setState({hasError: false, message: '', isChunkError: false});
    };

    render(): ReactNode {
        if (!this.state.hasError) {
            return this.props.children;
        }

        return (
            <div className="flex items-center justify-center min-h-screen px-4">
                <div className="max-w-md w-full text-center">
                    <h2 className="text-lg font-semibold text-slate-900 dark:text-white mb-2">
                        {this.state.isChunkError ? '页面资源加载失败' : '页面出错了'}
                    </h2>
                    <p className="text-sm text-slate-500 dark:text-slate-400 mb-6">
                        {this.state.isChunkError
                            ? '可能是版本已更新或网络中断，重新加载即可恢复。'
                            : '页面渲染时发生异常，可重试或重新加载。'}
                    </p>
                    {this.state.message && (
                        <p className="text-xs text-slate-400 dark:text-slate-500 mb-6 break-all">
                            {this.state.message}
                        </p>
                    )}
                    <div className="flex items-center justify-center gap-3">
                        <button
                            type="button"
                            onClick={this.handleReload}
                            className="px-5 py-2 bg-primary-500 text-white rounded-lg hover:bg-primary-600 transition-colors"
                        >
                            重新加载
                        </button>
                        {!this.state.isChunkError && (
                            <button
                                type="button"
                                onClick={this.handleRetry}
                                className="px-5 py-2 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors"
                            >
                                重试
                            </button>
                        )}
                    </div>
                </div>
            </div>
        );
    }
}

export default ErrorBoundary;
