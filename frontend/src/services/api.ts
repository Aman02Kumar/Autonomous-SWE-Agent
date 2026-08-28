import { AgentRun, Repository, AgentMode, SystemSettings, CurrentUser, AuthStatus } from '../types';

const API_BASE = '/api';

/** Thrown so callers can react to specific failures (login needed, rate limited). */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number
  ) {
    super(message);
    this.name = 'ApiError';
  }

  get needsLogin() {
    return this.status === 401;
  }

  get rateLimited() {
    return this.status === 429;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, {
    ...init,
    headers: {
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...(init?.headers || {})
    },
    credentials: 'include'
  });

  if (!res.ok) {
    // Surface the API's own message instead of a generic string, so failures
    // like "no GitHub token" or a rate limit are actionable in the UI.
    let detail = `${res.status} ${res.statusText}`;
    try {
      const body = await res.json();
      const fromBody = body?.detail ?? body?.message ?? body?.error;
      if (fromBody) detail = typeof fromBody === 'string' ? fromBody : JSON.stringify(fromBody);
    } catch {
      /* response had no JSON body */
    }
    throw new ApiError(detail, res.status);
  }

  if (res.status === 204) return undefined as T;
  return res.json() as Promise<T>;
}

export function fetchRuns(): Promise<AgentRun[]> {
  return request<AgentRun[]>('/runs');
}

export function fetchRun(id: string): Promise<AgentRun> {
  return request<AgentRun>(`/runs/${id}`);
}

export function createRun(payload: {
  repo_name: string;
  issue_title: string;
  issue_body?: string;
  issue_id?: number;
  mode?: AgentMode;
  user_prompt?: string;
  repo_url?: string;
  base_branch?: string;
}): Promise<AgentRun> {
  return request<AgentRun>('/runs', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
}

export function approveRun(id: string): Promise<{
  status: string;
  pr_url?: string;
  pr_number?: number;
  error?: string;
}> {
  return request(`/runs/${id}/approve`, { method: 'POST' });
}

export function rejectRun(id: string, reason = ''): Promise<AgentRun> {
  return request<AgentRun>(`/runs/${id}/reject`, {
    method: 'POST',
    body: JSON.stringify({ reason })
  });
}

export function retryRun(id: string): Promise<AgentRun> {
  return request<AgentRun>(`/runs/${id}/retry`, { method: 'POST' });
}

/** Ask a running agent to stop at the next safe point between steps. */
export function cancelRun(id: string): Promise<{
  status: string;
  run_id: string;
  message: string;
}> {
  return request(`/runs/${id}/cancel`, { method: 'POST' });
}

// ------------------------------------------------------------------- auth

export function fetchAuthStatus(): Promise<AuthStatus> {
  return request<AuthStatus>('/auth/status');
}

/**
 * The signed-in user, or null when nobody is.
 *
 * <p>A 401 here is an expected state, not an error worth surfacing: it simply
 * means "show the sign-in button".
 */
export async function fetchCurrentUser(): Promise<CurrentUser | null> {
  try {
    return await request<CurrentUser>('/auth/me');
  } catch (e) {
    if (e instanceof ApiError && e.needsLogin) return null;
    throw e;
  }
}

export function logout(): Promise<{ status: string }> {
  return request('/auth/logout', { method: 'POST' });
}

/** Full page navigation, not fetch: the OAuth flow needs real redirects. */
export const GITHUB_LOGIN_URL = '/api/auth/github/login';

export function fetchRepos(): Promise<Repository[]> {
  return request<Repository[]>('/repos');
}

export function connectRepo(owner: string, name: string): Promise<Repository> {
  return request<Repository>('/repos', {
    method: 'POST',
    body: JSON.stringify({ owner, name })
  });
}

export function fetchRepoIssues(owner: string, repo: string): Promise<any[]> {
  return request<any[]>(`/repos/${owner}/${repo}/issues`);
}

export function fetchSettings(): Promise<SystemSettings> {
  return request<SystemSettings>('/settings');
}

export function updateSettings(payload: {
  gemini_api_key?: string;
  gemini_model?: string;
  github_token?: string;
  sandbox_mode?: string;
}): Promise<SystemSettings> {
  return request<SystemSettings>('/settings', {
    method: 'POST',
    body: JSON.stringify(payload)
  });
}
