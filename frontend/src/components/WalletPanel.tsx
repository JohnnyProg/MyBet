import { useState } from 'react';
import { ApiError, deposit, errorMessage, fmt, newIdempotencyKey } from '../api';
import type { Polled } from '../hooks';
import type { Wallet } from '../types';

/**
 * Balances of the current user plus a deposit form. A 404 from GET /wallets/{id} is not an error
 * here: it just means the user has not deposited yet (the first deposit opens the wallet).
 */
export default function WalletPanel({ userId, wallet }: { userId: string; wallet: Polled<Wallet | null> }) {
  const [amount, setAmount] = useState('100');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ ok: boolean; text: string }>();

  async function onDeposit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setMessage(undefined);
    try {
      // A new key per click: two clicks are two deposits. (Re-sending the *same* key would be
      // answered with the original 201 and credit only once.)
      await deposit(userId, newIdempotencyKey(), Number(amount));
      setMessage({ ok: true, text: `Deposited ${Number(amount).toFixed(2)}` });
      wallet.refresh();
    } catch (error) {
      setMessage({ ok: false, text: errorMessage(error) });
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel">
      <h2>Wallet</h2>
      {wallet.data === undefined && !wallet.error && <p className="muted">Loading…</p>}
      {wallet.error && <p className="error">{wallet.error}</p>}
      {wallet.data === null && <p className="muted">No wallet yet — make a first deposit to open it.</p>}
      {wallet.data && (
        <div className="balances">
          <div><span className="label">Available</span><span className="big">{fmt(wallet.data.available)}</span></div>
          <div><span className="label">Reserved</span><span className="big">{fmt(wallet.data.reserved)}</span></div>
        </div>
      )}
      <form className="row" onSubmit={onDeposit}>
        <input type="number" min="0.01" step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} />
        <button disabled={busy || !(Number(amount) > 0)}>Deposit</button>
      </form>
      {message && <p className={message.ok ? 'ok' : 'error'}>{message.text}</p>}
    </section>
  );
}

/** GET /wallets/{id}, mapping 404 ("never deposited") to null. */
export async function loadWalletOrNull(get: () => Promise<Wallet>): Promise<Wallet | null> {
  try {
    return await get();
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}
