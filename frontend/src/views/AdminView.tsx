import { useState } from 'react';
import { fmt, getLedger, listBetOutbox, listUserBets, listWalletOutbox, listWallets, time } from '../api';
import BetList from '../components/BetList';
import EventLog from '../components/EventLog';
import LedgerTable from '../components/LedgerTable';
import OutboxTable from '../components/OutboxTable';
import { usePolling } from '../hooks';

/**
 * The X-Ray: what the system is doing inside. Wallets and their ledgers (wallet_db), both outboxes
 * (bet_db and wallet_db) and the live stream of bet status changes. Everything is read-only.
 */
export default function AdminView() {
  const wallets = usePolling(() => listWallets(100), 5000);
  const [selected, setSelected] = useState<string>();
  const ledger = usePolling(() => getLedger(selected!, 100), 2000, [selected], !!selected);
  const bets = usePolling(() => listUserBets(selected!), 3000, [selected], !!selected);

  return (
    <div className="admin">
      <div className="grid even">
        <section className="panel">
          <h2>Wallets <span className="muted small">click a row to inspect it</span></h2>
          {wallets.error && <p className="error">{wallets.error}</p>}
          {wallets.data?.length === 0 && <p className="muted">No wallets yet.</p>}
          {!!wallets.data?.length && (
            <table>
              <thead><tr><th>User</th><th className="num">Available</th><th className="num">Reserved</th><th>Opened</th></tr></thead>
              <tbody>
                {wallets.data.map((w) => (
                  <tr key={w.userId} className={`clickable ${w.userId === selected ? 'selected' : ''}`}
                    onClick={() => setSelected(w.userId)}>
                    <td className="mono">{w.userId}</td>
                    <td className="num">{fmt(w.available)}</td>
                    <td className="num">{fmt(w.reserved)}</td>
                    <td>{time(w.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
        <EventLog />
      </div>

      {selected && (
        <div className="grid even">
          <section className="panel">
            <h2>Ledger <span className="mono small">{selected}</span></h2>
            {ledger.error && <p className="error">{ledger.error}</p>}
            {ledger.data && <LedgerTable entries={ledger.data} />}
          </section>
          <section className="panel">
            <h2>Bets <span className="mono small">{selected}</span></h2>
            {bets.error && <p className="error">{bets.error}</p>}
            {bets.data && <BetList bets={bets.data} />}
          </section>
        </div>
      )}

      <div className="grid even">
        <OutboxTable title="bet-service outbox" load={() => listBetOutbox(30)} />
        <OutboxTable title="wallet-service outbox" load={() => listWalletOutbox(30)} />
      </div>
    </div>
  );
}
