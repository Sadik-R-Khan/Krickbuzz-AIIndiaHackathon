import { useEffect, useState } from 'react';
import { RefreshCw, WifiOff, X } from 'lucide-react';
import { api } from '../api/client';
import type { MatchDetail } from '../types/contract';
import {
  formatCachedTime,
  readOfflineScorecard,
  saveOfflineScorecard,
} from '../utils/offlineScorecard';
import { PlayerAvatar } from './PlayerAvatar';
import { TeamFlag } from './TeamFlag';

interface ScorecardModalProps {
  matchId: string;
  open: boolean;
  onClose: () => void;
}

export function ScorecardModal({ matchId, open, onClose }: ScorecardModalProps) {
  const [detail, setDetail] = useState<MatchDetail | null>(null);
  const [activeInnings, setActiveInnings] = useState<number>(1);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [offlineSavedAt, setOfflineSavedAt] = useState<string | null>(null);

  const applyCached = (): boolean => {
    const cached = readOfflineScorecard(matchId);
    if (!cached) return false;
    setDetail(cached.detail);
    setActiveInnings(cached.detail.currentInnings);
    setOfflineSavedAt(cached.savedAt);
    return true;
  };

  const loadScorecard = async () => {
    setLoading(true);
    setError(null);
    if (typeof navigator !== 'undefined' && navigator.onLine === false) {
      if (!applyCached()) {
        setError('Offline and no cached scorecard is available yet.');
      }
      setLoading(false);
      return;
    }
    try {
      const data = await api.getMatch(matchId);
      setDetail(data);
      setActiveInnings(data.currentInnings);
      setOfflineSavedAt(null);
      saveOfflineScorecard(data);
    } catch (err) {
      if (!applyCached()) {
        setError(err instanceof Error ? err.message : 'Unable to load scorecard.');
      }
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (open) {
      void loadScorecard();
    }
  }, [open, matchId]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      document.body.style.overflow = prevOverflow;
    };
  }, [open, onClose]);

  if (!open) return null;

  const inningsList = detail?.scorecard.innings ?? [];
  const selected =
    inningsList.find((i) => i.inningsNumber === activeInnings) ?? inningsList[0] ?? null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/65 backdrop-blur-sm p-0 sm:p-4"
      role="dialog"
      aria-modal="true"
      aria-label="Full match scorecard"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="liquid-glass-modal w-full max-w-md max-h-[88vh] flex flex-col rounded-b-none sm:rounded-b-[24px] overflow-hidden">
        {/* Header */}
        <div className="px-4 py-3.5 border-b border-white/10 flex items-center justify-between gap-2 shrink-0">
          <div className="min-w-0">
            <h2 className="font-display text-[20px] font-bold uppercase tracking-wide text-on-surface">
              Full Scorecard
            </h2>
            {detail && (
              <p className="text-[12px] text-on-surface-variant truncate">{detail.title}</p>
            )}
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={loadScorecard}
              disabled={loading}
              aria-label="Refresh scorecard"
              className="liquid-glass-pill w-8 h-8 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/15 disabled:opacity-50"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            </button>
            <button
              type="button"
              onClick={onClose}
              aria-label="Close scorecard"
              className="liquid-glass-pill w-8 h-8 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/15"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto p-4 space-y-4">
          {offlineSavedAt && (
            <div className="glass-lens-amber rounded-full px-3 py-1.5 inline-flex items-center gap-1.5 text-[11px] font-semibold text-extra-amber-light">
              <WifiOff className="w-3.5 h-3.5 shrink-0" />
              <span>Offline — showing cached scorecard (updated {formatCachedTime(offlineSavedAt)})</span>
            </div>
          )}

          {error && (
            <div className="liquid-glass-wicket p-3 text-[13px] text-wicket-crimson-light">
              {error}
            </div>
          )}

          {loading && !detail && (
            <p className="py-10 text-center text-[13px] text-on-surface-variant">
              Loading scorecard…
            </p>
          )}

          {inningsList.length > 0 && (
            <div className="grid grid-cols-2 gap-1.5 p-1 rounded-full liquid-glass-pill">
              {[1, 2].map((num) => {
                const exists = inningsList.some((i) => i.inningsNumber === num);
                const innData = inningsList.find((i) => i.inningsNumber === num);
                const active = selected?.inningsNumber === num;
                return (
                  <button
                    key={num}
                    type="button"
                    disabled={!exists}
                    onClick={() => setActiveInnings(num)}
                    className={`min-h-[36px] rounded-full inline-flex items-center justify-center gap-1.5 text-[12px] font-semibold px-2.5 whitespace-nowrap transition-colors ${
                      active
                        ? 'glass-lens-active text-on-surface'
                        : exists
                          ? 'text-on-surface-variant hover:text-on-surface'
                          : 'text-on-surface-variant/40 cursor-not-allowed'
                    }`}
                  >
                    {innData && <TeamFlag teamCode={innData.battingTeam} size="sm" />}
                    <span>{num === 1 ? '1st Inn' : '2nd Inn'}</span>
                    {innData && (
                      <span className="tabular-nums text-[11px] opacity-85">
                        {innData.runs}/{innData.wickets}
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          )}

          {selected && (
            <>
              {/* Summary strip */}
              <div className="liquid-glass-tile px-3.5 py-2.5 flex items-center justify-between gap-2">
                <div>
                  <span className="inline-flex items-center gap-1.5 text-[12px] font-semibold uppercase tracking-wide text-on-primary-container">
                    <TeamFlag teamCode={selected.battingTeam} size="sm" />
                    {selected.battingTeam}
                  </span>
                  <div className="font-score text-[32px] font-bold leading-none text-on-surface tabular-nums mt-0.5">
                    {selected.runs}/{selected.wickets}
                  </div>
                </div>
                <div className="text-right text-[12px] text-on-surface-variant tabular-nums space-y-0.5">
                  <div>
                    Overs <strong className="text-on-surface">{selected.overs}</strong>
                  </div>
                  <div>
                    RR <strong className="text-on-surface">{selected.runRate.toFixed(2)}</strong>
                  </div>
                  {selected.requiredRunRate !== null && (
                    <div>
                      RRR <strong className="text-four-cyan-light">{selected.requiredRunRate.toFixed(2)}</strong>
                    </div>
                  )}
                </div>
              </div>

              {/* Batting table */}
              <div className="liquid-glass-card overflow-hidden">
                <div className="px-3.5 py-2 border-b border-white/10">
                  <h3 className="text-[12px] font-semibold uppercase tracking-wider text-on-surface-variant">
                    Batting
                  </h3>
                </div>
                <div className="overflow-x-auto">
                  <table className="w-full text-[12px]">
                    <thead className="liquid-glass-thead text-on-surface-variant uppercase text-[10px] tracking-wider">
                      <tr>
                        <th className="text-left font-semibold px-3.5 py-2">Batter</th>
                        <th className="text-right font-semibold px-2 py-2">R</th>
                        <th className="text-right font-semibold px-2 py-2">B</th>
                        <th className="text-right font-semibold px-2 py-2">4s</th>
                        <th className="text-right font-semibold px-2 py-2">6s</th>
                        <th className="text-right font-semibold px-3.5 py-2">SR</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-white/[0.06]">
                      {selected.batters.length === 0 ? (
                        <tr>
                          <td colSpan={6} className="px-3.5 py-4 text-center text-on-surface-variant">
                            No batting entries yet.
                          </td>
                        </tr>
                      ) : (
                        selected.batters.map((b) => (
                          <tr key={b.name}>
                            <td className="px-3.5 py-2">
                              <div className="flex items-center gap-2">
                                <PlayerAvatar
                                  name={b.name}
                                  teamCode={selected.battingTeam}
                                  size="sm"
                                  isStriker={!b.out}
                                />
                                <div className="min-w-0">
                                  <div className="font-semibold text-on-surface whitespace-nowrap">
                                    {b.name}
                                    {!b.out && <span className="text-primary ml-0.5">*</span>}
                                  </div>
                                  <div className="text-[11px] text-on-surface-variant">{b.dismissal}</div>
                                </div>
                              </div>
                            </td>
                            <td className="text-right px-2 py-2 font-semibold text-on-surface tabular-nums">{b.runs}</td>
                            <td className="text-right px-2 py-2 text-on-surface-variant tabular-nums">{b.balls}</td>
                            <td className="text-right px-2 py-2 text-on-surface-variant tabular-nums">{b.fours}</td>
                            <td className="text-right px-2 py-2 text-on-surface-variant tabular-nums">{b.sixes}</td>
                            <td className="text-right px-3.5 py-2 text-on-surface-variant tabular-nums">
                              {b.strikeRate.toFixed(1)}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
                <div className="liquid-glass-tray px-3.5 py-2 flex items-center justify-between text-[12px] text-on-surface-variant">
                  <span>Extras</span>
                  <span className="tabular-nums text-on-surface">
                    <strong>{selected.extras.total}</strong> (wd {selected.extras.wides}, nb {selected.extras.noBalls}, b {selected.extras.byes}, lb {selected.extras.legByes})
                  </span>
                </div>
              </div>

              {/* Bowling table */}
              <div className="liquid-glass-card overflow-hidden">
                <div className="px-3.5 py-2 border-b border-white/10">
                  <h3 className="text-[12px] font-semibold uppercase tracking-wider text-on-surface-variant">
                    Bowling
                  </h3>
                </div>
                <div className="overflow-x-auto">
                  <table className="w-full text-[12px]">
                    <thead className="liquid-glass-thead text-on-surface-variant uppercase text-[10px] tracking-wider">
                      <tr>
                        <th className="text-left font-semibold px-3.5 py-2">Bowler</th>
                        <th className="text-right font-semibold px-2 py-2">O</th>
                        <th className="text-right font-semibold px-2 py-2">R</th>
                        <th className="text-right font-semibold px-2 py-2">W</th>
                        <th className="text-right font-semibold px-3.5 py-2">Econ</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-white/[0.06]">
                      {selected.bowlers.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="px-3.5 py-4 text-center text-on-surface-variant">
                            No bowling entries yet.
                          </td>
                        </tr>
                      ) : (
                        selected.bowlers.map((bw) => (
                          <tr key={bw.name}>
                            <td className="px-3.5 py-2">
                              <div className="inline-flex items-center gap-2">
                                <PlayerAvatar
                                  name={bw.name}
                                  teamCode={selected.bowlingTeam}
                                  size="sm"
                                />
                                <span className="font-semibold text-on-surface whitespace-nowrap">{bw.name}</span>
                              </div>
                            </td>
                            <td className="text-right px-2 py-2 text-on-surface-variant tabular-nums">{bw.overs}</td>
                            <td className="text-right px-2 py-2 text-on-surface-variant tabular-nums">{bw.runsConceded}</td>
                            <td className="text-right px-2 py-2 font-semibold text-on-primary-container tabular-nums">{bw.wickets}</td>
                            <td className="text-right px-3.5 py-2 text-on-surface-variant tabular-nums">
                              {bw.economy.toFixed(2)}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
