import { short, time } from '../api';
import { usePolling } from '../hooks';
import type { OutboxRecord } from '../types';

/**
 * One service's transactional outbox, refreshed every 2 s. A record is written in the same DB
 * transaction as the business change (PENDING) and flipped to SENT once Kafka acknowledged it, so
 * PENDING rows that stay PENDING mean the relay is stuck or switched off.
 */
export default function OutboxTable({ title, load }: { title: string; load: () => Promise<OutboxRecord[]> }) {
  const outbox = usePolling(load, 2000);
  const pending = outbox.data?.filter((r) => r.status === 'PENDING').length ?? 0;
  return (
    <section className="panel">
      <h2>{title} <span className="muted small">newest {outbox.data?.length ?? 0}, {pending} pending</span></h2>
      {outbox.error && <p className="error">{outbox.error}</p>}
      {outbox.data?.length === 0 && <p className="muted">Empty.</p>}
      {!!outbox.data?.length && (
        <table>
          <thead><tr><th>Created</th><th>Topic</th><th>Key</th><th>Status</th><th>Sent</th><th>Payload</th></tr></thead>
          <tbody>
            {outbox.data.map((r) => (
              <tr key={r.id} className={r.status === 'PENDING' ? 'highlight' : ''}>
                <td>{time(r.createdAt)}</td>
                <td className="mono">{r.topic}</td>
                <td className="mono">{short(r.messageKey)}</td>
                <td><span className={`tag ${r.status.toLowerCase()}`}>{r.status}</span></td>
                <td>{time(r.sentAt)}</td>
                <td>
                  <details>
                    <summary>event {short(r.id)}</summary>
                    <pre>{pretty(r.payload)}</pre>
                  </details>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function pretty(payload: string): string {
  try {
    return JSON.stringify(JSON.parse(payload), null, 2);
  } catch {
    return payload; // show it as stored if it is not JSON
  }
}
