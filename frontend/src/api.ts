// Typed wrappers around fetch for every backend endpoint the UI uses.
// The browser only talks to its own origin: /api/bet/** goes to bet-service and /api/wallet/**
// to wallet-service (Nginx in Docker, the Vite proxy in dev), so there is no CORS to deal with.
import type {
  Bet, LeaderboardEntry, LedgerEntry, Match, Odds, OutboxRecord, PlaceBetResult, Problem, Selection, Wallet,
  WalletSummary,
} from './types';

export const BET_API = '/api/bet';
export const WALLET_API = '/api/wallet';

/** A non-2xx response; carries the problem-details body when the server sent one. */
export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem;

  constructor(status: number, problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${status}`);
    this.status = status;
    this.problem = problem;
  }
}

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(url, init);
  } catch {
    // Network failure, or the proxy could not reach the service at all.
    throw new ApiError(0, { status: 0, detail: 'Service unreachable' });
  }
  if (!response.ok) {
    let problem: Problem = { status: response.status };
    // Both services answer errors with application/problem+json; Nginx errors (502/504) are HTML.
    if ((response.headers.get('Content-Type') ?? '').includes('json')) {
      problem = { ...problem, ...(await response.json()) };
    }
    throw new ApiError(response.status, problem);
  }
  return (await response.json()) as T;
}

/**
 * A fresh Idempotency-Key for each new user action (a retry of the *same* action would reuse it).
 * crypto.randomUUID only exists on secure origins (https or localhost); opening the UI by LAN IP
 * over plain http falls back to Math.random, which is fine: the key must be unique, not secret.
 */
export function newIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

const json = (body: unknown, headers: Record<string, string> = {}): RequestInit => ({
  method: 'POST',
  headers: { 'Content-Type': 'application/json', ...headers },
  body: JSON.stringify(body),
});

// --- bet-service ---------------------------------------------------------------------------------

export const listMatches = () => request<Match[]>(`${BET_API}/matches`);

export const getOdds = (matchId: string) => request<Odds>(`${BET_API}/matches/${matchId}/odds`);

export const placeBet = (
  userId: string, idempotencyKey: string,
  bet: { matchId: string; selection: Selection; stake: number; expectedOdds: number },
) => request<PlaceBetResult>(`${BET_API}/bets`, json(bet, { 'X-User-Id': userId, 'Idempotency-Key': idempotencyKey }));

export const listUserBets = (userId: string) => request<Bet[]>(`${BET_API}/users/${userId}/bets`);

export const getLeaderboard = (limit = 10) => request<LeaderboardEntry[]>(`${BET_API}/leaderboard?limit=${limit}`);

export const listBetOutbox = (limit = 30) => request<OutboxRecord[]>(`${BET_API}/admin/outbox?limit=${limit}`);

/** URL of the SSE stream of bet status changes; all users when userId is omitted. */
export const betStreamUrl = (userId?: string) =>
  `${BET_API}/bets/stream${userId ? `?userId=${encodeURIComponent(userId)}` : ''}`;

// --- wallet-service ------------------------------------------------------------------------------

export const getWallet = (userId: string) => request<Wallet>(`${WALLET_API}/wallets/${userId}`);

export const deposit = (userId: string, idempotencyKey: string, amount: number) =>
  request<unknown>(`${WALLET_API}/wallets/${userId}/deposits`, json({ amount }, { 'Idempotency-Key': idempotencyKey }));

export const getLedger = (userId: string, limit = 100) =>
  request<LedgerEntry[]>(`${WALLET_API}/wallets/${userId}/transactions?limit=${limit}`);

export const listWallets = (limit = 100) => request<WalletSummary[]>(`${WALLET_API}/admin/wallets?limit=${limit}`);

export const listWalletOutbox = (limit = 30) =>
  request<OutboxRecord[]>(`${WALLET_API}/admin/outbox?limit=${limit}`);

// --- display helpers -----------------------------------------------------------------------------

/** Money and odds as the server sent them, always with 2 decimals. */
export const fmt = (n: number | undefined | null) => (n == null ? '–' : n.toFixed(2));

/** Local time with seconds, enough to follow events as they happen. */
export const time = (iso: string | null | undefined) => (iso ? new Date(iso).toLocaleTimeString() : '–');

/** Kickoff time; with the date when it is not today (bet_db keeps matches of earlier runs). */
export const kickoff = (iso: string) => {
  const d = new Date(iso);
  return d.toDateString() === new Date().toDateString()
    ? d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    : d.toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
};

/** First 8 characters of a UUID, which is plenty to tell ids apart on screen. */
export const short = (id: string | null | undefined) => (id ? id.slice(0, 8) : '–');

/** A readable message for any error thrown by the functions above. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return error.status === 0 ? 'Service unreachable' : `${error.status}: ${error.message}`;
  }
  return String(error);
}
