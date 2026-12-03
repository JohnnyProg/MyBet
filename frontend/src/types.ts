// TypeScript mirrors of the JSON the backend returns. Money and odds arrive as JSON numbers with
// 2 decimal places; the UI only displays them and never does arithmetic on money.

export type Selection = '1' | 'X' | '2';

/** bet-service GET /matches */
export interface Match {
  id: string;
  homeTeam: string;
  awayTeam: string;
  kickoffAt: string;
  status: 'CREATED' | 'STARTED' | 'FINISHED';
  /** Only when FINISHED. */
  result: Selection | null;
}

/** bet-service GET /matches/{id}/odds */
export interface Odds {
  matchId: string;
  market: string;
  odds: Record<Selection, number>;
  version: number;
  updatedAt: string;
}

export type BetStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'WON' | 'LOST';

/** bet-service GET /bets/{id}, GET /users/{id}/bets and the data of every `bet-status` SSE event */
export interface Bet {
  id: string;
  userId: string;
  matchId: string;
  selection: Selection;
  stake: number;
  odds: number;
  status: BetStatus;
  /** Only when REJECTED. */
  rejectionReason?: 'INSUFFICIENT_FUNDS' | 'WALLET_NOT_FOUND';
  /** Only when WON or LOST. */
  payout?: number;
  createdAt: string;
}

/** bet-service POST /bets (202) */
export interface PlaceBetResult {
  betId: string;
  status: 'PENDING';
}

/** bet-service GET /leaderboard */
export interface LeaderboardEntry {
  rank: number;
  userId: string;
  totalWinnings: number;
}

/** wallet-service GET /wallets/{userId} */
export interface Wallet {
  userId: string;
  available: number;
  reserved: number;
}

/** wallet-service GET /admin/wallets */
export interface WalletSummary extends Wallet {
  createdAt: string;
}

export type LedgerType = 'DEPOSIT' | 'RESERVE' | 'PAYOUT' | 'SETTLEMENT_LOSS';

/** wallet-service GET /wallets/{userId}/transactions */
export interface LedgerEntry {
  id: string;
  type: LedgerType;
  amount: number;
  /** null for DEPOSIT */
  betId: string | null;
  createdAt: string;
}

/** bet-service and wallet-service GET /admin/outbox */
export interface OutboxRecord {
  id: string;
  aggregateId: string;
  topic: string;
  messageKey: string;
  status: 'PENDING' | 'SENT';
  createdAt: string;
  sentAt: string | null;
  /** The event JSON exactly as stored, as a string. */
  payload: string;
}

/** RFC 9457 problem details, as both services return them on errors. Extra fields vary by error. */
export interface Problem {
  status: number;
  title?: string;
  detail?: string;
  /** e.g. ODDS_CHANGED, MATCH_FINISHED, REQUEST_IN_PROGRESS, CONCURRENT_UPDATE */
  reason?: string;
  /** With reason ODDS_CHANGED: the price the server has now. */
  currentOdds?: Record<Selection, number>;
  errors?: { field: string; message: string }[];
  [extra: string]: unknown;
}
