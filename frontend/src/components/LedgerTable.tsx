import { fmt, short, time } from '../api';
import type { LedgerEntry } from '../types';

/** Sign of each ledger type's effect on the wallet: deposits and payouts add, the rest moves money out of "available". */
const EFFECT: Record<LedgerEntry['type'], string> = {
  DEPOSIT: '+ available',
  RESERVE: 'available → reserved',
  PAYOUT: 'reserved released, + payout',
  SETTLEMENT_LOSS: 'reserved released (lost)',
};

/** A wallet's append-only ledger, newest first: every balance change is exactly one row. */
export default function LedgerTable({ entries }: { entries: LedgerEntry[] }) {
  if (entries.length === 0) return <p className="muted">No ledger entries.</p>;
  return (
    <table>
      <thead><tr><th>Time</th><th>Type</th><th className="num">Amount</th><th>Bet</th><th>Effect</th></tr></thead>
      <tbody>
        {entries.map((e) => (
          <tr key={e.id}>
            <td>{time(e.createdAt)}</td>
            <td><span className="tag">{e.type}</span></td>
            <td className="num">{fmt(e.amount)}</td>
            <td className="mono">{short(e.betId)}</td>
            <td className="muted small">{EFFECT[e.type]}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
