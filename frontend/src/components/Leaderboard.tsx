import { fmt, getLeaderboard, short } from '../api';
import { usePolling } from '../hooks';

/** Top winners from GET /leaderboard (Redis sorted set), refreshed every 10 s. */
export default function Leaderboard({ currentUser }: { currentUser?: string }) {
  const board = usePolling(() => getLeaderboard(10), 10000);
  return (
    <section className="panel">
      <h2>Leaderboard</h2>
      {board.error && <p className="error">{board.error}</p>}
      {board.data?.length === 0 && <p className="muted">Nobody has won yet.</p>}
      {!!board.data?.length && (
        <table>
          <thead><tr><th>#</th><th>User</th><th className="num">Winnings</th></tr></thead>
          <tbody>
            {board.data.map((e) => (
              <tr key={e.userId} className={e.userId === currentUser ? 'highlight' : ''}>
                <td>{e.rank}</td>
                <td className="mono">{short(e.userId)}{e.userId === currentUser && ' (you)'}</td>
                <td className="num">{fmt(e.totalWinnings)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
