'use client';

import React, { createContext, useContext, useState, useEffect, useCallback, ReactNode } from 'react';
import { User, AuthResponse } from '../types';
import { authService } from '../services/authService';
import { getAuthToken } from '../services/apiClient';

interface AuthContextType {
  user: User | null;
  token: string | null;
  isLoading: boolean;
  login: (email: string, password: string) => Promise<AuthResponse>;
  register: (email: string, displayName: string, password: string) => Promise<AuthResponse>;
  logout: () => void;
  refreshUser: () => void;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export const AuthProvider: React.FC<{ children: ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<User | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);

  const loadFromStorage = useCallback(() => {
    const currentToken = getAuthToken();
    const currentUser = authService.getCurrentUser();
    setToken(currentToken);
    setUser(currentUser);
    setIsLoading(false);
  }, []);

  useEffect(() => {
    const timer = setTimeout(() => {
      loadFromStorage();
    }, 0);

    const handleStorageChange = () => {
      loadFromStorage();
    };

    window.addEventListener('storage', handleStorageChange);
    window.addEventListener('snaproom_auth_change', handleStorageChange);

    return () => {
      clearTimeout(timer);
      window.removeEventListener('storage', handleStorageChange);
      window.removeEventListener('snaproom_auth_change', handleStorageChange);
    };
  }, [loadFromStorage]);

  const login = async (email: string, password: string): Promise<AuthResponse> => {
    const res = await authService.login(email, password);
    setToken(res.token);
    setUser(res.user);
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new Event('snaproom_auth_change'));
    }
    return res;
  };

  const register = async (email: string, displayName: string, password: string): Promise<AuthResponse> => {
    const res = await authService.register(email, displayName, password);
    setToken(res.token);
    setUser(res.user);
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new Event('snaproom_auth_change'));
    }
    return res;
  };

  const logout = () => {
    authService.logout();
    setToken(null);
    setUser(null);
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new Event('snaproom_auth_change'));
    }
  };

  const refreshUser = () => {
    loadFromStorage();
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        token,
        isLoading,
        login,
        register,
        logout,
        refreshUser,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = (): AuthContextType => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
