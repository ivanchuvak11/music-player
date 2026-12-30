import type { AuthSession } from '../types/music';

export const DEFAULT_SERVER_URL = 'http://89.168.123.71:5116';

const SESSION_KEY = 'mp_pc_auth_session_v1';
const SERVER_URL_KEY = 'mp_pc_server_url_v1';

export function getServerUrl(): string {
  try {
    const saved = localStorage.getItem(SERVER_URL_KEY)?.trim();
    if (saved && (saved.startsWith('http://') || saved.startsWith('https://'))) {
      return saved.replace(/\/+$/, '');
    }
  } catch {
    // ignore storage errors
  }
  return DEFAULT_SERVER_URL;
}

export function setServerUrl(url: string): string {
  const clean = url.trim().replace(/\/+$/, '') || DEFAULT_SERVER_URL;
  try {
    localStorage.setItem(SERVER_URL_KEY, clean);
  } catch {
    // ignore
  }
  return clean;
}

export function loadAuthSession(): AuthSession | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as AuthSession;
    return parsed?.accessToken ? parsed : null;
  } catch {
    return null;
  }
}

export function saveAuthSession(session: AuthSession | null): void {
  try {
    if (!session) localStorage.removeItem(SESSION_KEY);
    else localStorage.setItem(SESSION_KEY, JSON.stringify(session));
  } catch {
    // ignore
  }
}

let refreshPromise: Promise<AuthSession | null> | null = null;
const authExpiredListeners = new Set<() => void>();

export function onAuthExpired(listener: () => void): () => void {
  authExpiredListeners.add(listener);
  return () => {
    authExpiredListeners.delete(listener);
  };
}

function notifyAuthExpired() {
  for (const listener of authExpiredListeners) {
    try {
      listener();
    } catch {
      // ignore listener errors
    }
  }
}

async function refreshSession(): Promise<AuthSession | null> {
  if (refreshPromise) return refreshPromise;
  const current = loadAuthSession();
  if (!current?.refreshToken) return null;

  refreshPromise = (async () => {
    try {
      const res = await fetch(`${getServerUrl()}/api/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken: current.refreshToken }),
        signal: AbortSignal.timeout(15000),
      });
      if (!res.ok) {
        saveAuthSession(null);
        notifyAuthExpired();
        return null;
      }
      const data = await res.json();
      const next: AuthSession = {
        accessToken: data.accessToken || data.token,
        refreshToken: data.refreshToken || current.refreshToken,
        userId: data.userId ?? current.userId,
        username: data.username || current.username,
        email: data.email || current.email,
        expiresAt: Date.now() + (Number(data.expiresIn) || 7200) * 1000,
      };
      saveAuthSession(next);
      return next;
    } catch {
      return null;
    } finally {
      refreshPromise = null;
    }
  })();

  return refreshPromise;
}

export function localizeApiError(raw: string): string {
  const s = (raw || '').trim();
  const lower = s.toLowerCase();
  if (lower.includes('invalid email or password')) return 'Невірний email або пароль.';
  if (lower.includes('at least 8 characters')) return 'Пароль має містити щонайменше 8 символів.';
  if (lower.includes('already exists')) return 'Користувач із таким email уже існує.';
  if (lower.includes('username, email and password are required')) return 'Заповніть нікнейм, email та пароль.';
  if (lower.includes('already in favorites') && lower.includes('radio')) return 'Радіостанція вже в обраних.';
  if (lower.includes('already in favorites')) return 'Трек уже в улюблених.';
  if (lower.includes('already in this playlist')) return 'Трек уже є в цьому плейлісті.';
  if (lower.includes('playlist name is required')) return 'Введіть назву плейліста.';
  if (lower.includes('invalid or expired refresh token')) return 'Сесія закінчилася — увійдіть ще раз.';
  if (lower.includes('aborterror') || lower.includes('timed out') || lower.includes('timeout')) return 'Сервер не відповідає (таймаут).';
  if (lower.includes('failed to fetch') || lower.includes('networkerror')) return 'Немає зв’язку із сервером.';
  if (lower.includes('not found')) return 'Не знайдено на сервері.';
  return s || 'Сталася помилка запиту.';
}

export class ApiHttpError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export async function apiFetch<T>(
  path: string,
  options: RequestInit & { auth?: boolean; retryOn401?: boolean } = {},
): Promise<T> {
  const { auth = false, retryOn401 = true, ...fetchOpts } = options;
  const headers = new Headers(fetchOpts.headers);
  if (fetchOpts.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  const session = loadAuthSession();
  if (auth && session?.accessToken) {
    headers.set('Authorization', `Bearer ${session.accessToken}`);
  }

  const url = `${getServerUrl()}${path.startsWith('/') ? path : `/${path}`}`;
  const ctrl = new AbortController();
  const timeoutId = window.setTimeout(() => ctrl.abort(), 15000);
  const callerSignal = fetchOpts.signal;
  const onCallerAbort = () => ctrl.abort();
  if (callerSignal) {
    if (callerSignal.aborted) ctrl.abort();
    else callerSignal.addEventListener('abort', onCallerAbort, { once: true });
  }

  let res: Response;
  try {
    res = await fetch(url, { ...fetchOpts, headers, signal: ctrl.signal });
    // The search signal stays connected to fetch until the body is consumed.
    if (callerSignal && !auth) {
      const data = await readApiResponse<T>(res, true);
      ctrl.signal.throwIfAborted();
      return data;
    }
  } catch (err) {
    if (callerSignal && !auth) {
      callerSignal.throwIfAborted();
      if (ctrl.signal.aborted) throw new DOMException('Timeout', 'TimeoutError');
      throw err;
    }
    if (err instanceof DOMException && (err.name === 'AbortError' || err.name === 'TimeoutError')) {
      throw new Error('Сервер не відповідає (таймаут).');
    }
    throw new Error(localizeApiError(err instanceof Error ? err.message : 'Failed to fetch'));
  } finally {
    window.clearTimeout(timeoutId);
    callerSignal?.removeEventListener('abort', onCallerAbort);
  }

  if (res.status === 401 && auth && retryOn401 && session?.refreshToken) {
    const refreshed = await refreshSession();
    if (refreshed?.accessToken) {
      return apiFetch<T>(path, { ...options, retryOn401: false });
    }
  }

  return readApiResponse<T>(res);
}

async function readApiResponse<T>(res: Response, includeStatus = false): Promise<T> {
  if (!res.ok) {
    let msg = `HTTP ${res.status}`;
    try {
      const errBody = await res.json();
      if (errBody?.message) msg = errBody.message;
    } catch {
      // ignore non-json error
    }
    if (includeStatus) throw new ApiHttpError(res.status, localizeApiError(msg));
    throw new Error(localizeApiError(msg));
  }

  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}
