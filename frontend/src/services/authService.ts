import { apiRequest, setAuthToken, removeAuthToken, getAuthToken } from './apiClient';
import { User, AuthResponse } from '../types';

const USER_STORAGE_KEY = 'snaproom_current_user';

export const authService = {
  async register(email: string, displayName: string, password: string): Promise<AuthResponse> {
    const response = await apiRequest<AuthResponse>('/auth/register', {
        method: 'POST',
        body: JSON.stringify({ email, displayName, password }),
        skipAuth: true,
    });
    if (response.token) {
      setAuthToken(response.token);
      localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(response.user));
      }
    return response;
  },

  async login(email: string, password: string): Promise<AuthResponse> {
    const response = await apiRequest<AuthResponse>('/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
        skipAuth: true,
    });
    if (response.token) {
      setAuthToken(response.token);
      localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(response.user));
      }
    return response;
  },

  getCurrentUser(): User | null {
    if (typeof window === 'undefined') return null;
    const token = getAuthToken();
    if (!token) {
      // If there is no active JWT token, any cached user profile is invalid/stale
      localStorage.removeItem(USER_STORAGE_KEY);
      return null;
    }
    const stored = localStorage.getItem(USER_STORAGE_KEY);
    if (!stored) return null;
    try {
      const user = JSON.parse(stored) as User;
      // Filter out and purge any legacy mock guest objects
      if (!user || !user.id || !user.email || user.id === 'guest-user-123') {
        removeAuthToken();
        return null;
      }
      return user;
    } catch {
      removeAuthToken();
      return null;
    }
  },

  setCurrentUser(user: User): void {
    if (typeof window === 'undefined') return;
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(user));
  },

  isAuthenticated(): boolean {
    return !!getAuthToken();
  },

  logout(): void {
    removeAuthToken();
  },

};
