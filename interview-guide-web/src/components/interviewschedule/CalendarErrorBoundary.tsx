import {Component, type ErrorInfo, type ReactNode} from 'react';
import {AlertTriangle, RotateCcw} from 'lucide-react';
import {Button, Card} from '../ui';

interface Props {
    children: ReactNode;
}

interface State {
    hasError: boolean;
    error: Error | null;
}

export class CalendarErrorBoundary extends Component<Props, State> {
    public state: State = {
        hasError: false,
        error: null,
    };

    public static getDerivedStateFromError(error: Error): State {
        return {hasError: true, error};
    }

    public componentDidCatch(error: Error, errorInfo: ErrorInfo) {
        console.error('Calendar Error:', error, errorInfo);
    }

    public render() {
        if (this.state.hasError) {
            return (
                <Card className="text-center py-14">
                    <div
                        className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--danger-soft) text-(--danger) flex items-center justify-center">
                        <AlertTriangle className="w-6 h-6"/>
                    </div>
                    <h3 className="text-base font-semibold text-(--text) mb-1.5">
                        日历视图渲染异常
                    </h3>
                    <p className="text-sm text-(--text-muted) max-w-md mx-auto mb-5">
                        {this.state.error?.message || '加载日历画布时遇到未知问题，可重试刷新。'}
                    </p>
                    <Button
                        variant="primary"
                        size="sm"
                        onClick={() => {
                            this.setState({hasError: false, error: null});
                            window.location.reload();
                        }}
                    >
                        <RotateCcw className="w-4 h-4"/>
                        重新加载页面
                    </Button>
                </Card>
            );
        }

        return this.props.children;
    }
}
