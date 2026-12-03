import { fmt, short, time } from '../api';
import type { Bet } from '../types';

/** A table of bets, newest first. Used for "My bets" and in the Admin view. */
export default function BetList({ bets, showUser = false }: { bets: Bet[]; showUser?: boolean }) {
  if (bets.length === 0) return <p className="muted">No bets yet.</p>;
  return (
    <table>
      <thead>
        <tr>
          <th>Placed</th><th>Bet</th>{showUser && <th>User</th>}<th>Match</th><th>Pick</th>
          <th className="num">Stake</th><th className="num">Odds</th><th>Status</th><th className="num">Payout</th>
        </tr>
      </thead>
      <tbody>
        {bets.map((b) => (
          <tr key={b.id}>
            <td>{time(b.createdAt)}</td>
            <td className="mono">{short(b.id)}</td>
            {showUser && <td className="mono">{short(b.userId)}</td>}
            <td className="mono">{short(b.matchId)}</td>
            <td>{b.selection}</td>
            <td className="num">{fmt(b.stake)}</td>
            <td className="num">{fmt(b.odds)}</td>
            <td>
              <span className={`tag ${b.status.toLowerCase()}`}>{b.status}</span>
              {b.rejectionReason && <span className="muted small"> {b.rejectionReason}</span>}
            </td>
            <td className="num">{b.payout === undefined ? '' : fmt(b.payout)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Puts `bet` into `bets` (replacing the same id) and keeps newest-first order. */
export function mergeBet(bets: Bet[], bet: Bet): Bet[] {
  const others = bets.filter((b) => b.id !== bet.id);
  return [bet, ...others].sort((a, b) => b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id));
}
