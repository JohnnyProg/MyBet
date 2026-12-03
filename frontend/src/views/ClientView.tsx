import { useCallback, useState } from 'react';
import { betStreamUrl, errorMessage, getWallet, listUserBets } from '../api';
import BetList, { mergeBet } from '../components/BetList';
import BetSlip from '../components/BetSlip';
import Leaderboard from '../components/Leaderboard';
import MatchList, { type Pick } from '../components/MatchList';
import WalletPanel, { loadWalletOrNull } from '../components/WalletPanel';
import { useEventSource, usePolling } from '../hooks';
import type { Bet } from '../types';
import { createUser, loadCurrentUser, loadUsers, saveCurrentUser } from '../users';

/**
 * Playing the game: pick a user, deposit, bet on live odds and watch the bets move through
 * PENDING -> ACCEPTED/REJECTED -> WON/LOST in real time.
 */
export default function ClientView() {
  const [users, setUsers] = useState(loadUsers);
  const [userId, setUserId] = useState(loadCurrentUser);
  const [pick, setPick] = useState<Pick>();

  function switchUser(id: string) {
    saveCurrentUser(id);
    setUserId(id);
    setPick(undefined);
  }

  function newUser() {
    const id = createUser();
    setUsers(loadUsers());
    setUserId(id);
    setPick(undefined);
  }

  const wallet = usePolling(() => loadWalletOrNull(() => getWallet(userId!)), 2000, [userId], !!userId);

  // My bets: loaded in full whenever the stream (re)connects, then kept current by its events.
  const [bets, setBets] = useState<Bet[]>([]);
  const [betsError, setBetsError] = useState<string>();
  const reloadBets = useCallback(() => {
    if (!userId) return;
    listUserBets(userId).then((list) => { setBets(list); setBetsError(undefined); },
      (e) => setBetsError(errorMessage(e)));
  }, [userId]);
  const connected = useEventSource<Bet>(
    userId ? betStreamUrl(userId) : undefined,
    'bet-status',
    (bet) => {
      setBets((current) => mergeBet(current, bet));
      wallet.refresh(); // ACCEPTED reserves the stake, WON pays out: show the new balance now
    },
    () => { setBets([]); reloadBets(); },
  );

  return (
    <div className="client">
      <section className="panel userbar">
        <h2>User</h2>
        <div className="row">
          {users.length > 0 && (
            <select value={userId ?? ''} onChange={(e) => switchUser(e.target.value)}>
              {!userId && <option value="">— choose —</option>}
              {users.map((u) => <option key={u} value={u}>{u}</option>)}
            </select>
          )}
          <button onClick={newUser}>New user</button>
        </div>
        {!userId && <p className="muted">Create a user to start. Users are random ids kept in this browser.</p>}
      </section>

      {userId && (
        <div className="grid">
          <div className="col">
            <WalletPanel userId={userId} wallet={wallet} />
            <BetSlip userId={userId} pick={pick} onPlaced={() => { reloadBets(); wallet.refresh(); }}
              onClear={() => setPick(undefined)} />
            <Leaderboard currentUser={userId} />
          </div>
          <div className="col wide">
            <section className="panel">
              <h2>
                My bets <span className={`dot ${connected ? 'on' : 'off'}`} title={connected ? 'live' : 'disconnected'} />
                <span className="muted small">{connected ? 'live' : 'reconnecting…'}</span>
              </h2>
              {betsError && <p className="error">{betsError}</p>}
              <BetList bets={bets} />
            </section>
            <MatchList onPick={setPick} picked={pick} />
          </div>
        </div>
      )}
    </div>
  );
}
