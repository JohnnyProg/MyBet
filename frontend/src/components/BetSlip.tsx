import { useEffect, useState } from 'react';
import { ApiError, newIdempotencyKey, placeBet } from '../api';
import type { Selection } from '../types';
import type { Pick } from './MatchList';

const LABEL: Record<Selection, string> = { '1': 'home win', X: 'draw', '2': 'away win' };

/**
 * Places a bet at the price the user saw (expectedOdds). bet-service answers 409 ODDS_CHANGED with
 * the current price when it moved in the meantime; the slip then offers to bet again at that price.
 */
export default function BetSlip({ userId, pick, onPlaced, onClear }: {
  userId: string; pick?: Pick; onPlaced: () => void; onClear: () => void;
}) {
  const [stake, setStake] = useState('10');
  const [price, setPrice] = useState<number>();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ ok: boolean; text: string }>();
  /** Set after a 409 ODDS_CHANGED: the new price to offer. */
  const [newPrice, setNewPrice] = useState<number>();

  // A new pick resets the slip to the clicked price.
  useEffect(() => { setPrice(pick?.price); setNewPrice(undefined); setMessage(undefined); }, [pick]);

  if (!pick) {
    return (
      <section className="panel">
        <h2>Bet slip</h2>
        <p className="muted">Pick a price in the match list.</p>
      </section>
    );
  }

  async function place(expectedOdds: number) {
    if (!pick) return;
    setBusy(true);
    setMessage(undefined);
    setNewPrice(undefined);
    try {
      // Each attempt is a new request, so it gets its own Idempotency-Key.
      const result = await placeBet(userId, newIdempotencyKey(), {
        matchId: pick.match.id, selection: pick.selection, stake: Number(stake), expectedOdds,
      });
      setMessage({ ok: true, text: `Bet ${result.betId.slice(0, 8)} placed — ${result.status}` });
      onPlaced();
    } catch (error) {
      setMessage({ ok: false, text: describe(error) });
      if (error instanceof ApiError && error.problem.reason === 'ODDS_CHANGED' && error.problem.currentOdds) {
        setNewPrice(error.problem.currentOdds[pick.selection]);
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel">
      <h2>Bet slip</h2>
      <p>
        <strong>{pick.match.homeTeam} – {pick.match.awayTeam}</strong><br />
        Selection <strong>{pick.selection}</strong> ({LABEL[pick.selection]}) at <strong>{price?.toFixed(2)}</strong>
      </p>
      <form className="row" onSubmit={(e) => { e.preventDefault(); if (price) void place(price); }}>
        <label>Stake <input type="number" min="0.01" step="0.01" value={stake} onChange={(e) => setStake(e.target.value)} /></label>
        <button disabled={busy || !(Number(stake) > 0)}>Place bet</button>
        <button type="button" className="secondary" onClick={onClear}>Clear</button>
      </form>
      {message && <p className={message.ok ? 'ok' : 'error'}>{message.text}</p>}
      {newPrice !== undefined && (
        <button disabled={busy} onClick={() => { setPrice(newPrice); void place(newPrice); }}>
          Bet at the new price {newPrice.toFixed(2)}
        </button>
      )}
    </section>
  );
}

/** Readable text for the errors POST /bets documents. */
function describe(error: unknown): string {
  if (!(error instanceof ApiError)) return String(error);
  const { status, problem } = error;
  if (status === 409 && problem.reason === 'ODDS_CHANGED') {
    return problem.currentOdds ? 'The odds changed before your bet arrived.' : 'The odds are not available any more.';
  }
  if (status === 409 && problem.reason === 'MATCH_FINISHED') return 'The match is finished; no more bets on it.';
  if (status === 409 && problem.reason === 'REQUEST_IN_PROGRESS') return 'This bet is already being processed.';
  if (status === 429) return 'Too many bets in one second — wait a moment and try again.';
  if (status === 503) return 'Betting is unavailable right now (Redis is down). Try again later.';
  if (status === 400) return `Invalid bet: ${problem.errors?.map((e) => `${e.field} ${e.message}`).join(', ') ?? error.message}`;
  if (status === 0) return 'bet-service is unreachable.';
  return `${status}: ${error.message}`;
}
