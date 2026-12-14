const RAW_API_BASE_URL = process.env.NEXT_PUBLIC_API_BASE_URL?.trim().replace(/\/+$/, '') || '';

export function getApiBaseUrl(): string {
  if (!RAW_API_BASE_URL) {
    throw new Error('NEXT_PUBLIC_API_BASE_URL environment variable is not configured.');
  }
  return RAW_API_BASE_URL;
}

const TOKEN_STORAGE_KEY = 'snaproom_jwt_token';
const USER_STORAGE_KEY = 'snaproom_current_user';

export const getAuthToken = (): string | null => {
  if (typeof window === 'undefined') return null;
  return localStorage.getItem(TOKEN_STORAGE_KEY);
};

export const setAuthToken = (token: string): void => {
  if (typeof window === 'undefined') return;
  localStorage.setItem(TOKEN_STORAGE_KEY, token);
};

export const removeAuthToken = (): void => {
  if (typeof window === 'undefined') return;
  localStorage.removeItem(TOKEN_STORAGE_KEY);
  localStorage.removeItem(USER_STORAGE_KEY);
  window.dispatchEvent(new Event('snaproom_auth_change'));
};

export class ApiError extends Error {
  status: number;
  data: unknown;

  constructor(message: string, status: number, data?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.data = data;
  }
}

interface RequestOptions extends RequestInit {
  params?: Record<string, string | number | boolean | undefined>;
  skipAuth?: boolean;
}

export async function apiRequest<T>(
  endpoint: string,
  options: RequestOptions = {}
): Promise<T> {
  const { params, skipAuth, headers = {}, ...customConfig } = options;

  let url = `${getApiBaseUrl()}${endpoint.startsWith('/') ? endpoint : `/${endpoint}`}`;

  if (params) {
    const searchParams = new URLSearchParams();
    Object.entries(params).forEach(([key, value]) => {
      if (value !== undefined) {
        searchParams.append(key, String(value));
      }
    });
    const queryString = searchParams.toString();
    if (queryString) {
      url += `${url.includes('?') ? '&' : '?'}${queryString}`;
    }
  }

  const token = !skipAuth ? getAuthToken() : null;

  const requestHeaders: Record<string, string> = {
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    ...(headers as Record<string, string>),
  };

  // If body is not FormData or Blob, default to application/json
  if (customConfig.body && !(customConfig.body instanceof FormData) && !(customConfig.body instanceof Blob)) {
    requestHeaders['Content-Type'] = 'application/json';
  }

  try {
    const response = await fetch(url, {
      headers: requestHeaders,
      ...customConfig,
    });

    if (!response.ok) {
      if (response.status === 401 && !skipAuth) {
        // Token is expired or invalid; clear stale credentials
        removeAuthToken();
      }

      let errorData: unknown = null;
      try {
        errorData = await response.json();
      } catch {
        try {
          errorData = await response.text();
        } catch {
          errorData = null;
        }
      }

      const parsedError = errorData as Record<string, unknown> | string | null;
      const rawMessage =
        (typeof parsedError === 'object' && parsedError !== null && ((parsedError.message as string) || (parsedError.error as string))) ||
        (typeof parsedError === 'string' && parsedError) ||
        '';

      // Sanitize messages so internal server or infrastructure details never leak to user
      let message = rawMessage;
      if (!message || message.includes('Exception') || message.includes('SQL') || message.includes('org.hibernate') || message.includes('http://') || message.includes('500')) {
        if (response.status === 401) {
          message = 'Please sign in with your email and password to continue.';
        } else if (response.status === 403) {
          message = 'Access denied. You do not have permission for this room or action.';
        } else if (response.status === 404) {
          message = 'The requested resource or room was not found.';
        } else {
          message = 'An unexpected server error occurred. Please try again.';
        }
      }

      throw new ApiError(message, response.status, errorData);
    }

    // Check if response is empty (e.g. 204 No Content, 202 Accepted without body)
    const contentType = response.headers.get('content-type');
    if (!contentType || !contentType.includes('application/json')) {
      return (await response.text()) as unknown as T;
    }

    return (await response.json()) as T;
  } catch (error) {
    if (error instanceof ApiError) {
      throw error;
    }
    throw new ApiError(
      error instanceof Error ? error.message : 'Network error or service unavailable',
      0
    );
  }
}
