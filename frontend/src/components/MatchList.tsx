import { useState } from 'react';
import { getOdds, kickoff, listMatches } from '../api';
import { usePolling } from '../hooks';
import type { Match, Odds, Selection } from '../types';

const SELECTIONS: Selection[] = ['1', 'X', '2'];
/** Finished matches shown unless the user expands the list (bet_db keeps every match ever played). */
const FINISHED_SHOWN = 10;

export interface Pick {
  match: Match;
  selection: Selection;
  /** The price shown when the user clicked; sent as expectedOdds. */
  price: number;
}

/**
 * The match catalog with live 1X2 prices. bet-service has no odds stream, so the UI polls:
 * the catalog every 5 s and the odds of every unfinished match every 2 s (both are cheap: the odds
 * come from Redis). Clicking a price picks it for the bet slip.
 */
export default function MatchList({ onPick, picked }: { onPick: (pick: Pick) => void; picked?: Pick }) {
  const [showAllFinished, setShowAllFinished] = useState(false);
  const matches = usePolling(listMatches, 5000);
  const open = (matches.data ?? []).filter((m) => m.status !== 'FINISHED');
  const openIds = open.map((m) => m.id).join(',');

  // One request per unfinished match; a match whose odds are not published yet (404) is skipped.
  const odds = usePolling(async () => {
    const results = await Promise.allSettled(open.map((m) => getOdds(m.id)));
    const byMatch: Record<string, Odds> = {};
    results.forEach((r) => { if (r.status === 'fulfilled') byMatch[r.value.matchId] = r.value; });
    return byMatch;
  }, 2000, [openIds]);

  // Unfinished matches first (by kickoff), then finished ones, most recent first.
  const sorted = [...(matches.data ?? [])].sort((a, b) =>
    a.status === 'FINISHED' && b.status === 'FINISHED' ? b.kickoffAt.localeCompare(a.kickoffAt)
      : a.status === 'FINISHED' ? 1 : b.status === 'FINISHED' ? -1 : a.kickoffAt.localeCompare(b.kickoffAt));

  const finishedCount = sorted.filter((m) => m.status === 'FINISHED').length;
  const hidden = showAllFinished ? 0 : Math.max(0, finishedCount - FINISHED_SHOWN);
  const visible = hidden ? sorted.slice(0, sorted.length - hidden) : sorted;

  return (
    <section className="panel">
      <h2>Matches</h2>
      {matches.error && <p className="error">{matches.error}</p>}
      {matches.data?.length === 0 && <p className="muted">No matches yet — odds-feed creates them shortly after start.</p>}
      <table>
        <thead>
          <tr><th>Match</th><th>Kickoff</th><th>Status</th><th>1</th><th>X</th><th>2</th></tr>
        </thead>
        <tbody>
          {visible.map((m) => {
            const prices = odds.data?.[m.id];
            return (
              <tr key={m.id}>
                <td>{m.homeTeam} – {m.awayTeam}</td>
                <td>{kickoff(m.kickoffAt)}</td>
                <td><span className={`tag ${m.status.toLowerCase()}`}>{m.status}</span></td>
                {m.status === 'FINISHED'
                  ? SELECTIONS.map((s) => (
                    <td key={s} className={m.result === s ? 'result' : 'muted'}>{m.result === s ? '✓' : ''}</td>))
                  : SELECTIONS.map((s) => (
                    <td key={s}>
                      {prices ? (
                        <button
                          className={`price ${picked?.match.id === m.id && picked.selection === s ? 'selected' : ''}`}
                          onClick={() => onPick({ match: m, selection: s, price: prices.odds[s] })}
                        >
                          {prices.odds[s].toFixed(2)}
                        </button>
                      ) : <span className="muted">–</span>}
                    </td>))}
              </tr>
            );
          })}
        </tbody>
      </table>
      {finishedCount > FINISHED_SHOWN && (
        <button className="secondary small" onClick={() => setShowAllFinished(!showAllFinished)}>
          {showAllFinished ? 'Show fewer finished matches' : `Show ${hidden} older finished matches`}
        </button>
      )}
      <p className="muted small">Odds refresh every 2 s. Click a price to bet on it.</p>
    </section>
  );
}
