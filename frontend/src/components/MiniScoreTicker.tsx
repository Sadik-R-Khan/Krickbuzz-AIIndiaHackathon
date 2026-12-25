import { ChevronRight } from 'lucide-react';
import type { ConnectionStatus } from '../hooks/useMatchSocket';
import type { CompactScorecard, MatchSummary } from '../types/contract';
import { getBattingTeam } from '../utils/cricket';

interface MiniScoreTickerProps {
  match: MatchSummary;
  scorecard: CompactScorecard;
  connectionStatus: ConnectionStatus;
  onOpenScorecard: () => void;
}

export function MiniScoreTicker({
  match,
  scorecard,
  connectionStatus,
  onOpenScorecard,
}: MiniScoreTickerProps) {
  const battingTeam = getBattingTeam(match.teamA, match.teamB, scorecard.innings);
  const runsNeeded =
    scorecard.targetRuns !== null ? Math.max(0, scorecard.targetRuns - scorecard.runs) : null;
  const remainingBalls = Math.max(0, match.oversLimit * 6 - scorecard.legalBalls);

  const statusDot =
    connectionStatus === 'live'
      ? 'bg-primary animate-pulse'
      : connectionStatus === 'reconnecting'
        ? 'bg-extra-amber animate-pulse'
        : 'bg-wicket-crimson';

  const statusText =
    connectionStatus === 'live'
      ? 'LIVE'
      : connectionStatus === 'reconnecting'
        ? 'SYNC'
        : 'OFFLINE';

  const statusColor =
    connectionStatus === 'live'
      ? 'text-on-primary-container'
      : connectionStatus === 'reconnecting'
        ? 'text-extra-amber-light'
        : 'text-wicket-crimson-light';

  return (
    <button
      type="button"
      onClick={onOpenScorecard}
      aria-label={`Open full scorecard for ${battingTeam} ${scorecard.runs} for ${scorecard.wickets}`}
      className="liquid-glass-bar w-full px-3.5 py-2.5 flex items-center justify-between gap-2 text-left hover:bg-white/[0.06] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
    >
      <div className="flex items-center gap-2 min-w-0 overflow-hidden whitespace-nowrap text-[12px]">
        <span className="font-display text-[17px] font-bold text-on-surface tracking-wide uppercase tabular-nums shrink-0 leading-none">
          <span className="text-on-primary-container mr-1">{battingTeam}</span>
          {scorecard.runs}/{scorecard.wickets}
        </span>
        <span className="text-on-surface-variant/60 shrink-0" aria-hidden="true">•</span>
        <span className="text-on-surface-variant tabular-nums shrink-0">
          {scorecard.overs} ov
        </span>
        {runsNeeded !== null && (
          <>
            <span className="text-on-surface-variant/60 shrink-0 hidden min-[370px]:inline" aria-hidden="true">•</span>
            <span className="text-on-primary-container font-medium tabular-nums truncate hidden min-[370px]:inline">
              {runsNeeded > 0 ? `Need ${runsNeeded} off ${remainingBalls}b` : 'Target reached'}
            </span>
          </>
        )}
      </div>

      <div className="flex items-center gap-1.5 shrink-0">
        <span className={`inline-flex items-center gap-1 text-[10px] font-semibold tracking-wide ${statusColor}`}>
          <span className={`w-1.5 h-1.5 rounded-full ${statusDot}`} />
          {statusText}
        </span>
        <ChevronRight className="w-3.5 h-3.5 text-on-surface-variant" />
      </div>
    </button>
  );
}
