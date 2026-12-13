import {request} from './request';
import type {AuthCredentialsRequest, AuthResponse, AuthUser} from '../types/auth';

export const authApi = {
    login: (data: AuthCredentialsRequest) =>
        request.post<AuthResponse>('/api/auth/login', data, {skipAuthHandling: true}),

    register: (data: AuthCredentialsRequest) =>
        request.post<AuthResponse>('/api/auth/register', data, {skipAuthHandling: true}),

    me: () => request.get<AuthUser>('/api/auth/me'),
};

export default authApi;