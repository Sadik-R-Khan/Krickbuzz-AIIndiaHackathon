import { useMemo, useState } from 'react';
import { ArrowRight, Zap } from 'lucide-react';
import { api } from '../api/client';
import type { Ball, CompactScorecard, MatchSummary, ReactionEvent } from '../types/contract';
import { computeRequiredRunRate, getBattingTeam } from '../utils/cricket';
import { BallBadge } from './BallBadge';
import { PlayerAvatar } from './PlayerAvatar';
import { ReactionBar } from './ReactionBar';
import { TeamFlag } from './TeamFlag';

interface ScoreboardCardProps {
  match: MatchSummary;
  scorecard: CompactScorecard;
  balls: Ball[];
  reactionEvents: ReactionEvent[];
  isAdmin: boolean;
  onOpenScorecard: () => void;
}

interface ActiveBatterStats {
  name: string;
  runs: number;
  balls: number;
}

interface ActiveBowlerStats {
  name: string;
  wickets: number;
  runsConceded: number;
  legalBalls: number;
}

export function ScoreboardCard({
  match,
  scorecard,
  balls,
  reactionEvents,
  isAdmin,
  onOpenScorecard,
}: ScoreboardCardProps) {
  const [simulating, setSimulating] = useState(false);
  const [simError, setSimError] = useState<string | null>(null);

  const battingTeam = getBattingTeam(match.teamA, match.teamB, scorecard.innings);
  const bowlingTeam = battingTeam === match.teamA ? match.teamB : match.teamA;

  const targetRuns = scorecard.targetRuns;
  const runsNeeded = targetRuns !== null ? Math.max(0, targetRuns - scorecard.runs) : null;
  const remainingBalls = Math.max(0, match.oversLimit * 6 - scorecard.legalBalls);
  const rrr = computeRequiredRunRate(
    targetRuns,
    scorecard.runs,
    scorecard.legalBalls,
    match.oversLimit,
  );

  // Derive active innings balls in chronological order for batter/bowler strip & "This Over"
  const { thisOverBalls, striker, nonStriker, bowler, currentOverDisplay } = useMemo(() => {
    const inningsBalls = balls
      .filter((b) => b.innings === scorecard.innings)
      .sort((a, b) => a.seq - b.seq);

    const lastBall = inningsBalls[inningsBalls.length - 1];
    const overNum = lastBall ? lastBall.over : 1;
    const overBalls = inningsBalls.filter((b) => b.over === overNum);

    const batMap = new Map<string, ActiveBatterStats>();
    const bowlMap = new Map<string, ActiveBowlerStats>();

    for (const b of inningsBalls) {
      const s = batMap.get(b.batsman) ?? { name: b.batsman, runs: 0, balls: 0 };
      s.runs += b.runsBat;
      if (b.extrasType !== 'WIDE') s.balls += 1;
      batMap.set(b.batsman, s);

      if (!batMap.has(b.nonStriker)) {
        batMap.set(b.nonStriker, { name: b.nonStriker, runs: 0, balls: 0 });
      }

      const bw = bowlMap.get(b.bowler) ?? { name: b.bowler, wickets: 0, runsConceded: 0, legalBalls: 0 };
      if (b.isLegal) bw.legalBalls += 1;
      if (b.extrasType === 'NONE' || b.extrasType === 'WIDE' || b.extrasType === 'NO_BALL') {
        bw.runsConceded += b.runsBat + b.extrasRuns;
      }
      if (b.isWicket && b.wicketType !== 'RUN_OUT') {
        bw.wickets += 1;
      }
      bowlMap.set(b.bowler, bw);
    }

    return {
      thisOverBalls: overBalls,
      striker: lastBall ? batMap.get(lastBall.batsman) ?? null : null,
      nonStriker: lastBall ? batMap.get(lastBall.nonStriker) ?? null : null,
      bowler: lastBall ? bowlMap.get(lastBall.bowler) ?? null : null,
      currentOverDisplay: overNum,
    };
  }, [balls, scorecard.innings]);

  const handleSimulate = async () => {
    setSimError(null);
    setSimulating(true);
    try {
      await api.simulateBall(match.id);
    } catch (err) {
      setSimError(err instanceof Error ? err.message : 'Simulate failed.');
    } finally {
      setSimulating(false);
    }
  };

  return (
    <section className="liquid-glass-hero overflow-hidden" aria-label="Live scoreboard">
      <div className="p-4 space-y-3">
        {/* Top metadata row: [Flag] IND [VS] AUS [Flag] */}
        <div className="flex items-start justify-between gap-2">
          <div className="min-w-0">
            <div className="flex items-center gap-2 flex-wrap">
              <h1 className="inline-flex items-center gap-1.5 font-display text-[20px] font-bold leading-6 tracking-wide text-on-surface uppercase whitespace-nowrap">
                <TeamFlag teamCode={match.teamA} size="md" />
                <span>{match.teamA}</span>
                <span className="liquid-glass-pill rounded px-1.5 py-0.5 font-sans text-[10px] font-bold tracking-wider text-on-surface-variant leading-none">
                  VS
                </span>
                <span>{match.teamB}</span>
                <TeamFlag teamCode={match.teamB} size="md" />
              </h1>
              <span className="liquid-glass-pill rounded-full px-2 py-0.5 text-[11px] font-semibold text-on-surface-variant whitespace-nowrap">
                {scorecard.innings === 1 ? '1st Inn' : '2nd Inn'}
              </span>
            </div>
            <p className="text-[12px] text-on-surface-variant truncate mt-1">{match.venue}</p>
          </div>

          {isAdmin && (
            <button
              type="button"
              onClick={handleSimulate}
              disabled={simulating}
              className="liquid-glass-pill-active inline-flex items-center gap-1 rounded-full px-3 h-8 text-[12px] font-semibold text-on-primary-container whitespace-nowrap shrink-0 hover:bg-primary/30 disabled:opacity-60 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              <Zap className="w-3.5 h-3.5" strokeWidth={2.2} />
              {simulating ? 'Bowling…' : 'Simulate'}
            </button>
          )}
        </div>

        {/* Target / Need strip in innings 2 */}
        {targetRuns !== null && (
          <div className="liquid-glass-tile px-3 py-1.5 flex items-center justify-between gap-2 text-[12px]">
            <span className="text-on-surface-variant">
              Target <strong className="text-on-surface tabular-nums font-semibold">{targetRuns}</strong>
            </span>
            <span className="text-on-primary-container font-semibold tabular-nums whitespace-nowrap">
              {runsNeeded !== null && runsNeeded > 0
                ? `Need ${runsNeeded} off ${remainingBalls}b`
                : 'Target reached'}
            </span>
          </div>
        )}

        {/* Hero Score, Active Striker Portrait & Rates */}
        <div
          className="flex items-center justify-between gap-2.5 sm:gap-3 pt-0.5"
          aria-live="polite"
          aria-atomic="true"
        >
          <div className="flex items-center gap-2.5 sm:gap-3 min-w-0">
            {striker && (
              <PlayerAvatar
                name={striker.name}
                teamCode={battingTeam}
                size="hero"
                isStriker
              />
            )}
            <div className="flex items-baseline gap-2 min-w-0">
              <span className="text-[12px] sm:text-[13px] font-semibold tracking-wider text-on-primary-container uppercase shrink-0">
                {battingTeam}
              </span>
              <span className="font-score text-[42px] sm:text-score-hero text-on-surface tabular-nums leading-none whitespace-nowrap">
                {scorecard.runs}/{scorecard.wickets}
              </span>
            </div>
          </div>

          <div className="text-right shrink-0 space-y-0.5">
            <div className="text-[14px] font-semibold text-on-surface tabular-nums leading-tight">
              {scorecard.overs} <span className="text-on-surface-variant font-normal text-[12px]">ov</span>
            </div>
            <div className="flex items-center justify-end gap-2 text-[11px] text-on-surface-variant tabular-nums">
              <span>
                CRR <strong className="text-on-surface font-semibold">{scorecard.runRate.toFixed(2)}</strong>
              </span>
              {rrr !== null && (
                <span>
                  RRR <strong className="text-four-cyan-light font-semibold">{rrr.toFixed(2)}</strong>
                </span>
              )}
            </div>
          </div>
        </div>

        {simError && (
          <p className="text-[12px] text-wicket-crimson-light bg-wicket-crimson/10 border border-wicket-crimson/30 rounded-lg px-2.5 py-1.5">
            {simError}
          </p>
        )}

        {/* Readable 2-row batter / bowler strip with PlayerAvatars + Scorecard button */}
        <div className="pt-2.5 border-t border-white/10 space-y-2">
          <div className="grid grid-cols-1 gap-2 text-[13px]">
            <div className="flex items-center justify-between gap-2 flex-wrap">
              {striker ? (
                <div className="inline-flex items-center gap-2 min-w-0">
                  <PlayerAvatar name={striker.name} teamCode={battingTeam} size="sm" isStriker />
                  <span className="text-on-surface font-medium whitespace-nowrap">
                    {striker.name}
                    <span className="text-primary ml-0.5">*</span>{' '}
                    <span className="tabular-nums font-semibold">
                      {striker.runs}
                      <span className="text-on-surface-variant font-normal text-[12px]">({striker.balls})</span>
                    </span>
                  </span>
                </div>
              ) : (
                <span className="text-on-surface-variant">Waiting for first ball…</span>
              )}
              {nonStriker && nonStriker.name !== striker?.name && (
                <div className="inline-flex items-center gap-2 min-w-0">
                  <PlayerAvatar name={nonStriker.name} teamCode={battingTeam} size="sm" />
                  <span className="text-on-surface-variant whitespace-nowrap">
                    {nonStriker.name}{' '}
                    <span className="tabular-nums text-on-surface/90">
                      {nonStriker.runs}
                      <span className="text-on-surface-variant text-[12px]">({nonStriker.balls})</span>
                    </span>
                  </span>
                </div>
              )}
            </div>

            <div className="flex items-center justify-between gap-2">
              <div className="inline-flex items-center gap-2 min-w-0 text-[12px] text-on-surface-variant">
                {bowler ? (
                  <>
                    <PlayerAvatar name={bowler.name} teamCode={bowlingTeam} size="sm" />
                    <span className="whitespace-nowrap truncate">
                      <span className="text-on-surface/90 font-medium">{bowler.name}</span>{' '}
                      <span className="tabular-nums text-on-surface font-semibold">
                        {bowler.wickets}/{bowler.runsConceded}
                      </span>{' '}
                      <span className="tabular-nums">
                        ({Math.floor(bowler.legalBalls / 6)}.{bowler.legalBalls % 6} ov)
                      </span>
                    </span>
                  </>
                ) : (
                  <span>Bowling: {bowlingTeam}</span>
                )}
              </div>

              <button
                type="button"
                onClick={onOpenScorecard}
                className="liquid-glass-pill inline-flex items-center gap-1 rounded-full px-3 h-7 text-[12px] font-semibold text-on-surface hover:bg-white/15 whitespace-nowrap shrink-0 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
              >
                Scorecard
                <ArrowRight className="w-3.5 h-3.5" strokeWidth={2} />
              </button>
            </div>
          </div>
        </div>
      </div>

      {/* Integrated "This Over" + Live Crowd Reaction Wave recessed Liquid Glass tray */}
      <div className="liquid-glass-tray px-4 py-2.5">
        <div className="flex items-center gap-3">
          <span className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant whitespace-nowrap shrink-0 tabular-nums">
            Over {currentOverDisplay}
          </span>
          <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
            {thisOverBalls.length > 0 ? (
              thisOverBalls.map((ball) => <BallBadge key={ball.seq} ball={ball} size="sm" />)
            ) : (
              <span className="text-[12px] text-on-surface-variant">No balls bowled yet</span>
            )}
          </div>
        </div>

        <ReactionBar matchId={match.id} reactionEvents={reactionEvents} />
      </div>
    </section>
  );
}
