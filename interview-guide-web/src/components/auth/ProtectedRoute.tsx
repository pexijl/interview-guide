import type {ReactNode} from 'react';
import {Navigate, Outlet, useLocation} from 'react-router-dom';
import {ROUTES} from '../../constants/routes';
import {useAuth} from '../../context/AuthContext';

interface ProtectedRouteProps {
    children?: ReactNode;
    requireAdmin?: boolean;
}

export function ProtectedRoute({children, requireAdmin = false}: ProtectedRouteProps) {
    const {status, isAdmin} = useAuth();
    const location = useLocation();

    if (status === 'initializing') {
        return (
            <div className="flex items-center justify-center min-h-screen">
                <div className="flex flex-col items-center gap-3">
                    <div
                        className="w-9 h-9 border-2 border-neutral-200 dark:border-neutral-700 border-t-neutral-900 dark:border-t-neutral-100 rounded-full animate-spin"/>
                    <p className="text-sm text-neutral-500 dark:text-neutral-400">正在校验登录状态...</p>
                </div>
            </div>
        );
    }

    if (status !== 'authenticated') {
        const redirect = encodeURIComponent(`${location.pathname}${location.search}${location.hash}`);
        return <Navigate to={`${ROUTES.login}?redirect=${redirect}`} replace/>;
    }

    if (requireAdmin && !isAdmin) {
        return <Navigate to={ROUTES.resumeHistory} replace/>;
    }

    return children ? <>{children}</> : <Outlet/>;
}

export default ProtectedRoute;
