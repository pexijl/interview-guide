export type UserRole = 'USER' | 'ADMIN';

export interface AuthUser {
    userId: number;
    username: string;
    role: UserRole;
    admin: boolean;
}

export interface AuthCredentialsRequest {
    username: string;
    password: string;
}

export interface AuthResponse {
    token: string;
    userId: number;
    username: string;
    role: UserRole;
}
