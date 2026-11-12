// Typed fetch wrapper for the admin API.

let jwt = localStorage.getItem('jwt') ?? '';

export function setJwt(token: string) {
  jwt = token;
  localStorage.setItem('jwt', token);
}

export function getJwt() {
  return jwt;
}

export function clearJwt() {
  jwt = '';
  localStorage.removeItem('jwt');
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

export async function api<T = unknown>(path: string, opts: RequestInit = {}): Promise<T> {
  const res = await fetch(path, {
    ...opts,
    headers: {
      'Content-Type': 'application/json',
      ...(jwt ? { Authorization: `Bearer ${jwt}` } : {}),
      ...opts.headers,
    },
  });
  if (res.status === 401) {
    clearJwt();
    if (!window.location.pathname.startsWith('/login')) {
      window.location.assign('/login');
    }
    throw new ApiError(401, '登录已过期');
  }
  if (!res.ok) {
    const body = (await res.json().catch(() => ({}))) as { message?: string };
    throw new ApiError(res.status, body.message ?? `HTTP ${res.status}`);
  }
  if (res.status === 204) return undefined as T;
  return (await res.json()) as T;
}

// ---- shared types ----

export interface SyncStatus {
  running: boolean;
  lastRun?: string;
  lastSuccess?: string;
  channelsSynced: number;
  epgDaysSynced: number;
  errors: string[];
}

export interface SessionInfo {
  id: string;
  kind: 'live' | 'hls';
  clientIP: string;
  target: string;
  channel: string;
  tokenId: number;
  startedAt: string;
  lastActive: string;
  bytes: number;
}

export interface Overview {
  version: string;
  buildDate: string;
  channels: { total: number; enabled: number };
  epgCoverage: Record<string, number>;
  epgToday: number;
  sync: SyncStatus;
  sessions: SessionInfo[];
  tokens: number;
}

export interface AdminChannel {
  uuid: string;
  num: string;
  name: string;
  customName: string;
  category: string;
  multicastHost: string;
  resolutions: number;
  isShowBack: boolean;
  enabled: boolean;
}

export interface TokenRow {
  id: number;
  name: string;
  createdAt: string;
  lastUsed?: string;
  revoked: boolean;
}

export interface Program {
  channelUuid: string;
  date: string;
  name: string;
  start: number;
  end: number;
  catchupUrl?: string;
}

export interface Settings {
  source: { provider: string; apiHost: string; abilityString: string; cron: string };
  proxy: {
    enabled: boolean;
    externalAddr: string;
    hlsCacheEnabled: boolean;
    hlsCacheTTL: string;
    groupsJoined: number;
  };
}

export function fmtBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  if (n < 1024 * 1024 * 1024) return `${(n / 1024 / 1024).toFixed(1)} MB`;
  return `${(n / 1024 / 1024 / 1024).toFixed(2)} GB`;
}
