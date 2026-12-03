import { useState } from 'react';
import { betStreamUrl, fmt, short } from '../api';
import { useEventSource } from '../hooks';
import type { Bet } from '../types';

/** Most events kept in memory; older ones drop off the end. */
const MAX_EVENTS = 200;

interface LoggedEvent { receivedAt: Date; bet: Bet; seq: number }

/**
 * Live log of every bet status change in the system: GET /bets/stream without userId. Watching a
 * bet go PENDING -> ACCEPTED -> WON here is the saga and settlement happening in real time.
 */
export default function EventLog() {
  const [events, setEvents] = useState<LoggedEvent[]>([]);
  const connected = useEventSource<Bet>(betStreamUrl(), 'bet-status', (bet) =>
    setEvents((current) => [{ receivedAt: new Date(), bet, seq: (current[0]?.seq ?? 0) + 1 }, ...current].slice(0, MAX_EVENTS)));

  return (
    <section className="panel">
      <h2>
        Live bet events <span className={`dot ${connected ? 'on' : 'off'}`} />
        <span className="muted small">{connected ? 'connected' : 'disconnected — reconnecting…'}</span>
        {events.length > 0 && <button className="secondary small" onClick={() => setEvents([])}>Clear</button>}
      </h2>
      {events.length === 0 && <p className="muted">Waiting for events… place a bet in the Client view.</p>}
      {events.length > 0 && (
        <table>
          <thead><tr><th>Received</th><th>Bet</th><th>User</th><th>Status</th><th className="num">Stake</th><th className="num">Payout</th></tr></thead>
          <tbody>
            {events.map(({ receivedAt, bet, seq }) => (
              <tr key={seq}>
                <td>{receivedAt.toLocaleTimeString()}</td>
                <td className="mono">{short(bet.id)}</td>
                <td className="mono">{short(bet.userId)}</td>
                <td>
                  <span className={`tag ${bet.status.toLowerCase()}`}>{bet.status}</span>
                  {bet.rejectionReason && <span className="muted small"> {bet.rejectionReason}</span>}
                </td>
                <td className="num">{fmt(bet.stake)}</td>
                <td className="num">{bet.payout === undefined ? '' : fmt(bet.payout)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
